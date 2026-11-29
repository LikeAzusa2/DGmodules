package com.likeazusa2.dgmodules.logic;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class ExecutionSlashGeometry {
    public static final double RANGE = 3.0;
    private static final float BASE_TILT = 40F;
    private static final double CONE_DOT = Math.cos(Math.toRadians(58));

    private ExecutionSlashGeometry() {}

    public static boolean inCone(Vec3 eye, Vec3 center, Vec3 look) {
        Vec3 delta = center.subtract(eye);
        double distanceSqr = delta.lengthSqr();
        return distanceSqr > 0.01 && distanceSqr <= RANGE * RANGE && look.dot(delta.normalize()) >= CONE_DOT;
    }

    /** Finds a contact within the slash cone and range, including off-axis edges of the box. */
    static Vec3 hitboxHit(Vec3 eye, AABB box, Vec3 look) {
        Vec3 nearest = clamp(box, eye);
        Vec3 delta = nearest.subtract(eye);
        double rangeSqr = RANGE * RANGE;
        if (delta.lengthSqr() > rangeSqr) return null;
        if (look.dot(delta) >= CONE_DOT * delta.length()) return nearest;

        Vec3 contact = box.clip(eye, eye.add(look.scale(RANGE))).orElse(null);
        double reach = RANGE;
        if (contact != null && contact.distanceToSqr(eye) <= rangeSqr) {
            reach = eye.distanceTo(contact);
        } else {
            // Each clamped ray point is as far forward as the box permits at its
            // distance. Find where its cone margin peaks, stopping at the range limit.
            double max = RANGE / CONE_DOT;
            reach = 0;
            Vec3 best = delta;
            for (int i = 0; i < 20; i++) {
                double t = (reach + max) * 0.5;
                Vec3 candidate = clamp(box, eye.add(look.scale(t))).subtract(eye);
                double distanceSqr = candidate.lengthSqr();
                double coneDistance = CONE_DOT * t;
                if (distanceSqr > rangeSqr || distanceSqr < coneDistance * coneDistance) {
                    max = t;
                } else {
                    reach = t;
                    best = candidate;
                }
            }
            if (look.dot(best) < CONE_DOT * best.length()) return null;
            contact = eye.add(best);
        }

        // The clamped ray enters the cone before this contact. Find its first entry
        // so overlapping parts can be ranked by where the slash reaches them.
        double low = 0;
        for (int i = 0; i < 16; i++) {
            double t = (low + reach) * 0.5;
            Vec3 candidate = clamp(box, eye.add(look.scale(t)));
            Vec3 offset = candidate.subtract(eye);
            if (look.dot(offset) >= CONE_DOT * offset.length()) {
                reach = t;
                contact = candidate;
            } else {
                low = t;
            }
        }
        return contact;
    }

    private static Vec3 clamp(AABB box, Vec3 point) {
        return new Vec3(Mth.clamp(point.x, box.minX, box.maxX), Mth.clamp(point.y, box.minY, box.maxY),
                Mth.clamp(point.z, box.minZ, box.maxZ));
    }

    public static Vec3 look(float yaw, float pitch) {
        return Vec3.directionFromRotation(pitch, Mth.wrapDegrees(yaw));
    }

    public static Aim aim(float startYaw, float startPitch, float yaw, float pitch, HumanoidArm arm) {
        return aim(startYaw, startPitch, yaw, pitch, arm, Adjustment.NONE);
    }

    public static Aim aim(float startYaw, float startPitch, float yaw, float pitch, HumanoidArm arm,
                          Adjustment adjustment) {
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        yaw = Mth.wrapDegrees(yaw);
        float turn = Mth.clamp(side * Mth.wrapDegrees(yaw - Mth.wrapDegrees(startYaw)), -50, 50);
        // The unadjusted swipe keeps the vanilla base tilt; an adjusted swipe is centered instead:
        // the tip orbits the look axis by the roll (0 = neutral, i.e. screen down; positive roll
        // goes right, negative goes left) and the tilt payload mirrors that roll for the cut plane.
        boolean adjusted = adjustment.active();
        float tilt = adjusted ? adjustment.roll() : baseTilt(startPitch, pitch);
        double angle = Math.toRadians(yaw);
        Vec3 forward = look(yaw, pitch);
        Vec3 right = new Vec3(-Math.cos(angle), 0, -Math.sin(angle));
        Vec3 up = right.cross(forward).normalize();
        Vec3 swipe;
        if (adjusted) {
            swipe = right.scale(orbitX(adjustment.roll())).add(up.scale(orbitY(adjustment.roll())));
        } else {
            double slope = Math.toRadians(tilt);
            swipe = right.scale(side * Math.cos(slope)).add(up.scale(Math.sin(slope)));
        }
        return new Aim(yaw, pitch, turn, tilt, forward, swipe, side, adjustment);
    }

    /** X component of the aim-relative orbit: screen down at 0, right on positive, left on negative. */
    public static double orbitX(float degrees) {
        return Math.sin(Math.toRadians(degrees));
    }

    /** Y component of the aim-relative orbit: neutral (screen down) at 0. */
    public static double orbitY(float degrees) {
        return -Math.cos(Math.toRadians(degrees));
    }

    private static float baseTilt(float startPitch, float pitch) {
        return Mth.clamp(startPitch - pitch, -BASE_TILT, BASE_TILT);
    }

    /**
     * Manual aim adjustment carried alongside the aim. The same two float payload fields (roll,
     * offset) retain "neutral" as an adjusted state without a schema change: returning to neutral
     * stores negative zero in {@code roll}, so the stance is not destroyed by the adjustment going
     * back to zero (positive {@link #NONE} stays the untouched aim).
     */
    public record Adjustment(float roll, float offset) {
        /** Untouched aim (positive zero roll). Only produced before any drag. */
        public static final Adjustment NONE = new Adjustment(0F, 0F);
        private static final float MAX_OFFSET = .75F;
        private static final float MAX_ROLL = 75F;

        public boolean valid() {
            return Math.abs(roll) <= MAX_ROLL && Math.abs(offset) <= MAX_OFFSET;
        }

        public Adjustment drag(double x, double y, float startPitch, float pitch, HumanoidArm arm) {
            // Positive travel (and thus a positive x roll) goes right; the base tilt no longer
            // biases the range because the adjusted swipe is centered on the look axis.
            float nextRoll = Mth.clamp(roll + (float) (x * .25), -MAX_ROLL, MAX_ROLL);
            if (nextRoll == 0F) nextRoll = -0F;
            float nextOffset = Mth.clamp(offset - (float) (y * .004), -MAX_OFFSET, MAX_OFFSET);
            return new Adjustment(nextRoll, nextOffset);
        }

        public boolean active() {
            return Float.floatToRawIntBits(roll) != 0 || offset != 0;
        }
    }

    public record Aim(float yaw, float pitch, float turn, float tilt, Vec3 look, Vec3 swipe,
                      int side, Adjustment adjustment) {
        public float cutOffset() { return side * adjustment.offset(); }
    }

    public static CutPlane cutPlane(Vec3 attackerPosition, Vec3 eye, AABB bounds, Aim aim) {
        Vec3 center = bounds.getCenter();
        return cutPlaneAt(attackerPosition, bounds, bounds.clip(eye, center).orElse(center), aim);
    }

    static CutPlane cutPlaneAt(Vec3 attackerPosition, AABB bounds, Vec3 contact, Aim aim) {
        CutPlane base = new CutPlane(contact, planeNormal(attackerPosition, contact, aim.swipe()));
        float offset = aim.cutOffset();
        if (offset == 0) return base;

        Vec3 normal = base.normal();
        Vec3 center = bounds.getCenter();
        // The support point is on the selected side of the box. Interpolating to it moves the
        // plane along its normal while keeping the anchor on or inside the target at any angle.
        Vec3 support = new Vec3(supportCoordinate(normal.x * offset, bounds.minX, bounds.maxX, center.x),
                supportCoordinate(normal.y * offset, bounds.minY, bounds.maxY, center.y),
                supportCoordinate(normal.z * offset, bounds.minZ, bounds.maxZ, center.z));
        return new CutPlane(base.point().lerp(support, Math.abs(offset)), normal);
    }

    private static double supportCoordinate(double direction, double min, double max, double center) {
        return direction > 0 ? max : direction < 0 ? min : center;
    }

    public static CutPlane cutPlane(Vec3 attackerPosition, Vec3 eye, AABB bounds, Vec3 swipe) {
        Vec3 targetCenter = bounds.getCenter();
        Vec3 hitPoint = bounds.clip(eye, targetCenter).orElse(targetCenter);
        return new CutPlane(hitPoint, planeNormal(attackerPosition, hitPoint, swipe));
    }

    public static Vec3 planeNormal(Vec3 attackerPosition, Vec3 point, Vec3 swipe) {
        Vec3 towardTarget = point.subtract(attackerPosition).normalize();
        Vec3 normal = swipe.cross(towardTarget).normalize();
        if (normal.lengthSqr() < 1.0e-5) normal = towardTarget.cross(new Vec3(0, 1, 0)).normalize();
        if (normal.lengthSqr() < 1.0e-5) normal = new Vec3(1, 0, 0);
        return normal;
    }

    public record CutPlane(Vec3 point, Vec3 normal) {}
}
