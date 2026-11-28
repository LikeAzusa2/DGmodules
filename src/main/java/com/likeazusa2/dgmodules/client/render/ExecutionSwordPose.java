package com.likeazusa2.dgmodules.client.render;

import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry;
import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry.Aim;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class ExecutionSwordPose {
    // DE sword.obj (3.1.3.625): blade from -1.13 to -.07; grip from -.01 to .32.
    private static final float ORIGINAL_TIP_Z = -1.13F;
    private static final double BLADE_ROOT_Z = -.07;
    // The rendered blade is stretched in Z, so the tip used by the cut follows the visible blade.
    static final float TIP_Z = (float) extendBladeZ(ORIGINAL_TIP_Z);
    private static final float BUTT_Z = .462F;
    static final float PIVOT_Z = ORIGINAL_TIP_Z + (-ORIGINAL_TIP_Z - .07F) * .25F;
    static final float MAIN_Z = .075F;
    static final float OFF_Z = .235F;
    static final float RAISE_TICKS = 5;
    static final float SLASH_TICKS = 6;
    // The first-person hand pose cuts faster than the third-person body animation and the world beam.
    static final float FIRST_PERSON_SLASH_TICKS = 3;
    static final float RECOVER_TICKS = 3;
    static final float FIRST_PERSON_SETUP_TICKS = .75F;
    private static final float LOWERED_TICK = 3.65F;
    private static final float RISE_TICK = 4.60F;
    // Maximum transverse radius of the DE sword model around its local Z axis.
    private static final double MODEL_RADIUS = Math.hypot(.05, .23);

    private static final Vec3 FORWARD = new Vec3(0, 0, -1);
    private static final double SWEEP_DEGREES = 37;
    private static final double FACE_TILT_DEGREES = 7;
    private static final double FACE_SWING_DEGREES = 5;
    private static final Quaternionf MODEL_AXES = new Quaternionf().rotationZ(Mth.PI);

    private ExecutionSwordPose() {}

    static double extendBladeZ(double z) {
        return BLADE_ROOT_Z + 2 * (z - BLADE_ROOT_Z);
    }

    record Pose(Vec3 pivot, Quaternionf rotation, float scale) {
        Vec3 point(float rawZ) {
            return point(0, rawZ);
        }

        Vec3 point(float rawY, float rawZ) {
            var offset = rotation.transform(new Vector3f(0, rawY * scale, (rawZ - PIVOT_Z) * scale));
            return pivot.add(offset.x, offset.y, offset.z);
        }

        Pose at(float rawZ, Vec3 target) {
            var offset = rotation.transform(new Vector3f(0, 0, (rawZ - PIVOT_Z) * scale));
            return new Pose(target.subtract(offset.x, offset.y, offset.z), new Quaternionf(rotation), scale);
        }

        Pose translate(Vec3 offset) {
            return new Pose(pivot.add(offset), rotation, scale);
        }

        Pose blend(Pose to, float amount) {
            if (amount <= 0) return this;
            if (amount >= 1) return to;
            return new Pose(pivot.lerp(to.pivot, amount), new Quaternionf(rotation).slerp(to.rotation, amount),
                    Mth.lerp(amount, scale, to.scale));
        }

        void apply(PoseStack stack) {
            stack.translate(pivot.x, pivot.y, pivot.z);
            stack.mulPose(rotation);
            stack.scale(scale, scale, scale);
            stack.translate(0, 0, -PIVOT_Z);
        }
    }

    record Frame(Pose sword, float offhandBlend) {}

    static Frame solveThirdPerson(Pose idle, Aim aim, int side, float shoulderHeight,
                                  float raiseAge, float slashAge) {
        float ready = ease(raiseAge / RAISE_TICKS);
        double tilt = aim.tilt();
        double angle = 60 + .43 * aim.turn();
        Vec3 grip = new Vec3(side * .09, -.13, -.49).add(screenCutOffset(aim, side).scale(.45));
        Vec3 pivot = grip.add(direction(side, 0, 60).scale((MAIN_Z - PIVOT_Z) * idle.scale));
        Pose held = inView(pivot, direction(side, tilt, angle), idle.scale, side, false, shoulderHeight, 0);
        if (aim.adjustment().active()) {
            // Adjusted: follow the orbit radially toward the tip plus a little depth, so the blade
            // is never collinear with the 'up' axis inView uses. Release slides the pivot outwards.
            Vec3 radial = new Vec3(ExecutionSlashGeometry.orbitX(aim.adjustment().roll()),
                    ExecutionSlashGeometry.orbitY(aim.adjustment().roll()), 0).normalize();
            Vec3 gripPivot = new Vec3(0, .04, -.49);
            // Inward lifts the radial off the collinear 'up' axis; the grip sits where radial points.
            Vec3 inward = radial.scale(-1).add(0, 0, -.22).normalize();
            if (slashAge < 0) {
                held = inView(gripPivot, inward, idle.scale, side, false, shoulderHeight, 0);
            } else {
                float slash = thirdPersonSweep(slashAge);
                Vec3 sliding = gripPivot.add(radial.scale(.45 * slash));
                Pose swung = inView(sliding, inward, idle.scale, side, false, shoulderHeight, slash);
                if (slashAge <= SLASH_TICKS) {
                    float both = Mth.lerp(slash, ready, 1);
                    return new Frame(idle.blend(swung, both), both);
                }
                return recover(idle, swung, slashAge, SLASH_TICKS);
            }
        }
        if (slashAge < 0) return new Frame(idle.blend(held, ready), ready);

        float slash = thirdPersonSweep(slashAge);
        Vec3 swingingPivot = pivot.add(direction(side, tilt, 90).scale(.45 * slash))
                .add(FORWARD.scale(.095 * Math.sin(Math.PI * slash)));
        Pose swung = inView(swingingPivot, direction(side, tilt, angle + SWEEP_DEGREES * slash),
                idle.scale, side, false, shoulderHeight, slash);
        if (slashAge <= SLASH_TICKS) {
            float both = Mth.lerp(slash, ready, 1);
            return new Frame(idle.blend(swung, both), both);
        }
        return recover(idle, swung, slashAge, SLASH_TICKS);
    }

    static Frame solveFirstPerson(Pose idle, Aim aim, int side, float raiseAge, float slashAge, Cut cut,
                                  Matrix4f clip) {
        float ready = ease(raiseAge / RAISE_TICKS);
        if (slashAge < FIRST_PERSON_SETUP_TICKS) {
            Vec3 heldPivot = new Vec3(side * (.36 + .70 * steepCutBlend(aim)), -.34, -2.14)
                    .add(screenCutOffset(aim, side));
            double tilt = Mth.lerp(precisionRollBlend(aim), 10 + .43 * aim.tilt(), aim.tilt());
            double angle = 76 + .22 * aim.turn();
            Pose held = aim.adjustment().active()
                    ? orbitPose(idle, aim, side, clip)
                    : inView(heldPivot, direction(side, tilt, angle), idle.scale * 2, side, true, 0, 0);
            Pose release = idle.blend(held, ready);
            if (slashAge <= 0) return new Frame(release, ready);

            float t = ease(slashAge / FIRST_PERSON_SETUP_TICKS);
            Pose turned = release.blend(cut.setup, t).at(MAIN_Z,
                    release.point(MAIN_Z).lerp(cut.setup.point(MAIN_Z), t));
            return new Frame(turned, Mth.lerp(t, ready, 1));
        }
        if (slashAge <= FIRST_PERSON_SLASH_TICKS) return new Frame(cut.sweep(slashAge), 1);

        // Cross back below the screen before raising the sword into its idle pose.
        double drop = cut.drop;
        Vec3 down = new Vec3(0, -drop, 0);
        Pose cleared = cut.sweep(FIRST_PERSON_SLASH_TICKS);
        Pose belowEdge = cleared.translate(down);
        Pose belowIdle = idle.translate(down);
        if (slashAge < LOWERED_TICK) {
            return new Frame(cleared.blend(belowEdge, ease((slashAge - FIRST_PERSON_SLASH_TICKS)
                    / (LOWERED_TICK - FIRST_PERSON_SLASH_TICKS))), 1);
        }
        if (slashAge < RISE_TICK) {
            return new Frame(belowEdge.blend(belowIdle, ease((slashAge - LOWERED_TICK)
                    / (RISE_TICK - LOWERED_TICK))), 1);
        }
        float t = Mth.clamp((slashAge - RISE_TICK) / (FIRST_PERSON_SLASH_TICKS + RECOVER_TICKS - RISE_TICK), 0, 1);
        float rise = 1 - (1 - t) * (1 - t);
        return new Frame(belowIdle.blend(idle, rise), 1 - rise);
    }

    record Cut(Pose setup, Vec3 draw, double distance, double drop, boolean adjusted) {
        Pose sweep(float age) {
            return setup.translate(draw.scale(distance * position(firstPersonSweep(age))));
        }
    }

    /**
     * Adjusted first-person hold: the PIVOT_Z point sits exactly on the screen centre, so the
     * orbit only rolls the blade around it. The blade points radially against the orbit and the
     * grip drops on the selected side (or straight down when the orbit is at neutral), which keeps
     * the flat facing the camera.
     */
    private static Pose orbitPose(Pose idle, Aim aim, int side, Matrix4f clip) {
        float roll = aim.adjustment().roll();
        Vec3 inward = new Vec3(-ExecutionSlashGeometry.orbitX(roll), -ExecutionSlashGeometry.orbitY(roll), 0).normalize();
        Vec3 center = screenPoint(clip, new Vec3(0, 0, -2.14 - .35 * aim.adjustment().offset()), 0, 0);
        return inView(center, inward, idle.scale * 2, side, true, 0, 0);
    }

    /**
     * Shared 0..1 progress of the first-person outward draw: exactly the curve of
     * {@link Cut#sweep} (release age in ticks, {@code .75..3}). The world rift reads the same
     * value, so the seam cannot drift from the drawn blade.
     */
    static float firstPersonSweep(float age) {
        return Mth.clamp((age - FIRST_PERSON_SETUP_TICKS)
                / (FIRST_PERSON_SLASH_TICKS - FIRST_PERSON_SETUP_TICKS), 0, 1);
    }

    /**
     * Shared 0..1 progress of the third-person outward draw (release age in ticks, {@code 0..6}),
     * the same eased factor {@link #solveThirdPerson} swings the body with.
     */
    static float thirdPersonSweep(float age) {
        return ease(Mth.clamp(age / SLASH_TICKS, 0, 1));
    }

    /** Eased position along the draw for a linear 0..1 progress: accelerate out, never reverse. */
    static float position(float progress) {
        return progress * progress * (1.35F - .35F * progress);
    }

    static Cut cut(Pose idle, Aim aim, int side, Matrix4f clip, boolean recovering) {
        // The tip extends inwards from the hilt, with a shallow angle in pitch and depth.
        boolean adjusted = aim.adjustment().active();
        double tilt = Mth.lerp(precisionRollBlend(aim), -5 + .15 * aim.tilt(), -aim.tilt());
        double yaw = 90 + .085 * aim.turn();
        Vec3 offset = screenCutOffset(aim, side);
        Vec3 grip = screenPoint(clip, new Vec3(side * 1.21, -.43, -1.67).add(offset),
                side * .75 + offset.x, -.36 + offset.y);
        Pose setup = adjusted
                ? orbitPose(idle, aim, side, clip)
                : inView(grip, direction(-side, tilt, yaw), idle.scale * 2, side, true, 0, 0).at(MAIN_Z, grip);
        Vec3 draw = setup.point(MAIN_Z).subtract(setup.point(TIP_Z)).normalize();
        double distance = (1.7 + ORIGINAL_TIP_Z - TIP_Z) * setup.scale + .9;
        if (clip != null) {
            double edgeDistance = exitDistance(clip, setup, draw, side, 0);
            if (adjusted) {
                // A steep cut may leave through the top or bottom before it reaches a side.
                edgeDistance = Math.min(edgeDistance, exitDistance(clip, setup, draw, 0, 1));
                edgeDistance = Math.min(edgeDistance, exitDistance(clip, setup, draw, 0, -1));
                edgeDistance = Math.min(edgeDistance, exitDistance(clip, setup, draw, -side, 0));
            }
            if (Double.isFinite(edgeDistance)) distance = edgeDistance;
        }

        double drop = 2.7;
        if (clip != null && recovering) {
            var bottom = new ClipEdge(-clip.m01() - clip.m03(), -clip.m11() - clip.m13(),
                    -clip.m21() - clip.m23(), -clip.m31() - clip.m33());
            Vec3 cleared = setup.pivot.add(draw.scale(distance));
            // Enclose the rotating model during the below-screen traverse between the two pivots.
            double radius = Math.hypot(Math.max(BUTT_Z - PIVOT_Z, PIVOT_Z - TIP_Z), MODEL_RADIUS)
                    * Math.max(setup.scale, idle.scale);
            double start = Math.min(bottom.at(cleared), bottom.at(idle.pivot));
            double slope = -bottom.y;
            if (slope > 1.0e-6) drop = Math.max(0, (.04 + radius * bottom.normalLength() - start) / slope);
        }
        return new Cut(setup, draw, distance, drop, adjusted);
    }

    static float steepCutBlend(Aim aim) {
        return ease((Math.abs(aim.tilt()) - 50) / 40);
    }

    private static double precisionRollBlend(Aim aim) {
        return Math.min(1, Math.abs(aim.adjustment().roll()) / 20.0);
    }

    /**
     * Shoulder edge for the adjusted first-person arms. The signed orbit x picks the side the
     * blade and grip have swung to, so the arms follow through in both directions; at neutral the
     * value is zero and the shoulders stay anchored down at the bottom. The returned side is
     * {@code -1, 0, 1}: a neutral orbit gives {@code 0} (main-hand side, old layout), a positive
     * signed x keeps the main-hand side, a negative one swaps to the other side.
     */
    /** Signed horizontal orbit component in {@code [-1, 1]}, or {@code 0} when not adjusted. */
    static float orbitEdge(Aim aim) {
        return aim.adjustment().active()
                ? (float) ExecutionSlashGeometry.orbitX(aim.adjustment().roll()) : 0F;
    }

    private static Vec3 screenCutOffset(Aim aim, int side) {
        if (aim.cutOffset() == 0) return Vec3.ZERO;
        double tilt = Math.toRadians(aim.tilt());
        double amount = aim.adjustment().offset() * .30;
        return new Vec3(-side * Math.sin(tilt) * amount, Math.cos(tilt) * amount, 0);
    }

    private static double exitDistance(Matrix4f clip, Pose setup, Vec3 draw, int x, int y) {
        var edge = new ClipEdge(x * clip.m00() + y * clip.m01() - clip.m03(),
                x * clip.m10() + y * clip.m11() - clip.m13(), x * clip.m20() + y * clip.m21() - clip.m23(),
                x * clip.m30() + y * clip.m31() - clip.m33());
        double slope = edge.along(draw);
        if (slope <= 1.0e-6) return Double.POSITIVE_INFINITY;
        double start = Math.min(edge.at(setup.point(TIP_Z)), edge.at(setup.point(BUTT_Z)));
        double padding = MODEL_RADIUS * setup.scale * edge.normalLength();
        return Math.max(0, (.05 + padding - start) / slope);
    }

    private record ClipEdge(double x, double y, double z, double w) {
        double along(Vec3 d) { return x * d.x + y * d.y + z * d.z; }
        double at(Vec3 p) { return along(p) + w; }
        double normalLength() { return Math.sqrt(x * x + y * y + z * z); }
    }

    /** Place a hand-space point at an NDC position while keeping its original local depth. */
    static Vec3 screenPoint(Matrix4f clip, Vec3 seed, double x, double y) {
        if (clip == null) return seed;
        double a = clip.m00() - x * clip.m03(), b = clip.m10() - x * clip.m13();
        double c = clip.m01() - y * clip.m03(), d = clip.m11() - y * clip.m13();
        double det = a * d - b * c;
        if (Math.abs(det) < 1.0e-6) return seed;
        double u = -(clip.m20() - x * clip.m23()) * seed.z - (clip.m30() - x * clip.m33());
        double v = -(clip.m21() - y * clip.m23()) * seed.z - (clip.m31() - y * clip.m33());
        double px = (d * u - b * v) / det, py = (a * v - c * u) / det;
        return Double.isFinite(px) && Double.isFinite(py) ? new Vec3(px, py, seed.z) : seed;
    }

    static float cutArmBlend(float age) {
        if (age < FIRST_PERSON_SETUP_TICKS) return ease(age / FIRST_PERSON_SETUP_TICKS);
        return 1 - ease((age - RISE_TICK) / (FIRST_PERSON_SLASH_TICKS + RECOVER_TICKS - RISE_TICK));
    }


    private static Frame recover(Pose idle, Pose swung, float slashAge, float sweepTicks) {
        float recover = ease((slashAge - sweepTicks) / RECOVER_TICKS);
        return new Frame(swung.blend(idle, recover), 1 - recover);
    }

    /**
     * Moves the solved sword by translation only so the main grip sits on the main hand's reach
     * sphere. A free off hand pulls the grip onto the circle both arms can reach, blended with the
     * one-handed solution so the raise and recovery keep the main hand bound.
     */
    static Pose fit(Pose pose, Vec3 mainShoulder, Vec3 mainHand, Vec3 offShoulder, Vec3 offHand,
                    boolean twoHand, float blend) {
        double mainLength = mainHand.length();
        Vec3 desired = pose.point(MAIN_Z);
        Vec3 grip = onSphere(mainShoulder, desired, mainLength);
        if (twoHand && blend > 0) {
            Vec3 spacing = pose.point(OFF_Z).subtract(desired);
            Vec3 joined = twoHandGrip(desired, mainShoulder, mainLength, offShoulder.subtract(spacing),
                    offHand.length());
            if (joined != null) {
                Vec3 one = grip.subtract(mainShoulder).normalize();
                Vec3 both = joined.subtract(mainShoulder).normalize();
                Vec3 direction = one.scale(1 - blend).add(both.scale(blend));
                if (direction.lengthSqr() < 1.0e-8) direction = one;
                grip = mainShoulder.add(direction.normalize().scale(mainLength));
            }
        }
        return pose.at(MAIN_Z, grip);
    }

    private static Vec3 onSphere(Vec3 centre, Vec3 point, double radius) {
        Vec3 offset = point.subtract(centre);
        double length = offset.length();
        return centre.add(length < 1.0e-6 ? new Vec3(0, radius, 0) : offset.scale(radius / length));
    }

    private static Vec3 twoHandGrip(Vec3 desired, Vec3 mainShoulder, double mainLength, Vec3 offCentre,
                                    double offLength) {
        Vec3 axis = offCentre.subtract(mainShoulder);
        double distance = axis.length();
        if (distance < 1.0e-6) return null;
        double along = (mainLength * mainLength - offLength * offLength + distance * distance) / (2 * distance);
        double radiusSqr = mainLength * mainLength - along * along;
        if (radiusSqr < 0) return null; // The two reach spheres do not intersect.
        Vec3 unit = axis.scale(1 / distance);
        Vec3 centre = mainShoulder.add(unit.scale(along));
        Vec3 radial = desired.subtract(centre);
        radial = radial.subtract(unit.scale(radial.dot(unit)));
        if (radial.lengthSqr() < 1.0e-8) radial = FORWARD.subtract(unit.scale(FORWARD.dot(unit)));
        if (radial.lengthSqr() < 1.0e-8) radial = new Vec3(1, 0, 0).subtract(unit.scale(unit.x));
        return centre.add(radial.normalize().scale(Math.sqrt(radiusSqr)));
    }

    private static Vec3 direction(int side, double tilt, double angle) {
        double roll = Math.toRadians(tilt);
        double yaw = Math.toRadians(angle);
        return new Vec3(side * Math.cos(roll) * Math.sin(yaw), Math.sin(roll) * Math.sin(yaw), -Math.cos(yaw));
    }

    private static Pose inView(Vec3 pivot, Vec3 blade, float size, int side, boolean first,
                               float shoulderHeight, double slash) {
        Vec3 z = blade.scale(-1);
        Vec3 x;
        if (first) {
            // OBJ +X is the face normal. Projecting the signed camera direction into the plane
            // orthogonal to +Z keeps the flat visible as the sword rolls through the cut.
            Vec3 camera = new Vec3(0, 0, side);
            Vec3 normal = camera.subtract(z.scale(camera.dot(z)));
            if (normal.lengthSqr() < 1.0e-8) normal = new Vec3(0, 1, 0).subtract(z.scale(z.y));
            if (normal.lengthSqr() < 1.0e-8) normal = new Vec3(1, 0, 0);
            x = rotate(normal.normalize(), z, side * Math.toRadians(
                    FACE_TILT_DEGREES + FACE_SWING_DEGREES * Math.sin(Math.PI * slash)));
        } else {
            // OBJ +Y spans the edge; use the direction closest to up orthogonal to the blade.
            x = new Vec3(0, 1, 0).cross(z).normalize();
        }
        Vec3 y = z.cross(x).normalize();
        var rotation = new Matrix3f().setColumn(0, new Vector3f((float) x.x, (float) x.y, (float) x.z))
                .setColumn(1, new Vector3f((float) y.x, (float) y.y, (float) y.z))
                .setColumn(2, new Vector3f((float) z.x, (float) z.y, (float) z.z))
                .getNormalizedRotation(new Quaternionf());
        if (!first) {
            pivot = new Vec3(-pivot.x, shoulderHeight - pivot.y, pivot.z);
            rotation.premul(MODEL_AXES);
        }
        return new Pose(pivot, rotation, size);
    }

    private static Vec3 rotate(Vec3 vector, Vec3 axis, double radians) {
        return vector.scale(Math.cos(radians)).add(axis.cross(vector).scale(Math.sin(radians)));
    }

    static void applyDeTransform(PoseStack pose) {
        pose.translate(.29F, .29F, .5F);
        pose.mulPose(Axis.YP.rotationDegrees(-90));
        pose.mulPose(Axis.XP.rotationDegrees(45));
        pose.scale(1.125F, 1.125F, 1.125F);
    }

    static void inverseDeTransform(PoseStack pose) {
        pose.scale(1 / 1.125F, 1 / 1.125F, 1 / 1.125F);
        pose.mulPose(Axis.XP.rotationDegrees(-45));
        pose.mulPose(Axis.YP.rotationDegrees(90));
        pose.translate(-.29F, -.29F, -.5F);
    }

    private static float ease(float amount) {
        float t = Mth.clamp(amount, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
