package com.likeazusa2.dgmodules.client.render;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Clips the captured surfaces in the pose they had at the time of the slash. */
final class ExecutionCutMesh {
    private static final double EPSILON = 1.0e-6;
    private static final double WELD = 1.0e-4;
    private static final int MAX_LOOP_VERTICES = 256;
    private static final int CAP_COLOR = 0xffb3592c;
    private static final int POSITIVE = 1, NEGATIVE = 2, CROSSING = 4;

    private ExecutionCutMesh() {}

    record Vertex(Vec3 position, int color, float u, float v, int overlay, int light, Vec3 normal) {}
    record Face(RenderType type, List<Vertex> vertices) {}
    record Split(List<Face> positive, List<Face> negative) {}

    /** Keeps the requested plane when possible, fitting a missed hitbox plane to the posed mesh. */
    static Split splitModel(List<Face> source, Vec3 point, Vec3 unitNormal) {
        Split exact = split(source, point, unitNormal);
        if (exact != null) return exact;

        // A hitbox includes empty space around the model. Move only along the original normal
        // to the nearest face center whose projection spans both sides of a plane through it.
        double nearestDistance = Double.POSITIVE_INFINITY;
        double offset = 0;
        for (Face face : source) {
            List<Vertex> vertices = face.vertices();
            if (vertices.size() != 3 && vertices.size() != 4) continue;
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            double sum = 0;
            for (Vertex vertex : vertices) {
                double distance = vertex.position().subtract(point).dot(unitNormal);
                min = Math.min(min, distance);
                max = Math.max(max, distance);
                sum += distance;
            }
            double center = sum / vertices.size();
            if (center - min <= EPSILON || max - center <= EPSILON) continue;
            if (Math.abs(center) < nearestDistance) {
                nearestDistance = Math.abs(center);
                offset = center;
            }
        }
        return Double.isFinite(nearestDistance) ? split(source, point.add(unitNormal.scale(offset)), unitNormal) : null;
    }

    static Split split(List<Face> source, Vec3 point, Vec3 unitNormal) {
        List<Face> positive = new ArrayList<>();
        List<Face> negative = new ArrayList<>();
        Map<RenderType, Contours> contours = new LinkedHashMap<>();
        boolean crossedSurface = false;
        for (Face face : source) {
            List<Vertex> vertices = face.vertices();
            if (vertices.size() != 3 && vertices.size() != 4) continue;
            double[] distance = new double[vertices.size()];
            int sides = 0;
            for (int i = 0; i < distance.length; i++) {
                double value = vertices.get(i).position().subtract(point).dot(unitNormal);
                if (value > EPSILON) {
                    sides |= POSITIVE;
                    distance[i] = value;
                } else if (value < -EPSILON) {
                    sides |= NEGATIVE;
                    distance[i] = value;
                }
            }
            if (sides == 0) {
                Vec3 a = vertices.get(0).position();
                Vec3 b = vertices.get(1).position();
                Vec3 c = vertices.get(2).position();
                var destination = b.subtract(a).cross(c.subtract(a)).dot(unitNormal) > 0 ? negative : positive;
                destination.add(face);
            } else if (sides == (POSITIVE | NEGATIVE)) {
                crossedSurface = true;
                // Minecraft's quads use the 0-2 diagonal. Clip those same triangles if the quad crosses.
                clipTriangle(vertices, distance, 0, 1, 2, face.type(), positive, negative, contours);
                if (vertices.size() == 4) {
                    clipTriangle(vertices, distance, 0, 2, 3, face.type(), positive, negative, contours);
                }
            } else {
                (sides == POSITIVE ? positive : negative).add(face);
                for (int i = 0; i < distance.length; i++) {
                    int j = (i + 1) % distance.length;
                    if (distance[i] == 0 && distance[j] == 0) {
                        addEdge(contours, face.type(), vertices.get(i), vertices.get(j), sides);
                    }
                }
            }
        }
        if (positive.isEmpty() || negative.isEmpty()) return null;

        Vec3 reference = Math.abs(unitNormal.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 u = reference.cross(unitNormal).normalize();
        Vec3 v = unitNormal.cross(u);
        int capCount = 0;
        for (Contours group : contours.values()) {
            capCount += group.cap(point, u, v, unitNormal, positive, negative);
        }
        if (capCount == 0 && contours.size() > 1) {
            // Some renderers split one closed shell between materials.
            Contours combined = new Contours();
            for (Contours group : contours.values()) group.copyEdgesTo(combined);
            capCount = combined.cap(point, u, v, unitNormal, positive, negative);
        }
        // Open model layers can be sliced even when their intersection has no closed cap.
        return crossedSurface || capCount > 0 ? new Split(positive, negative) : null;
    }

    private static void clipTriangle(List<Vertex> vertices, double[] distance, int a, int b, int c,
                                     RenderType type, List<Face> positive, List<Face> negative,
                                     Map<RenderType, Contours> contours) {
        int[] indices = {a, b, c};
        List<Vertex> front = new ArrayList<>(4);
        List<Vertex> back = new ArrayList<>(4);
        List<Vertex> edge = new ArrayList<>(2);
        boolean positiveSide = false;
        boolean negativeSide = false;
        for (int i = 0; i < 3; i++) {
            int current = indices[i];
            int next = indices[(i + 1) % 3];
            Vertex from = vertices.get(current);
            double start = distance[current];
            double end = distance[next];
            if (start >= 0) front.add(from);
            if (start <= 0) back.add(from);
            if (start == 0) edge.add(from);
            positiveSide |= start > 0;
            negativeSide |= start < 0;
            if (start * end < 0) {
                Vertex crossing = interpolate(from, vertices.get(next), start / (start - end));
                front.add(crossing);
                back.add(crossing);
                edge.add(crossing);
            }
        }
        if (positiveSide && front.size() >= 3) positive.add(new Face(type, front));
        if (negativeSide && back.size() >= 3) negative.add(new Face(type, back));
        if (edge.size() == 2) {
            int kind = positiveSide && negativeSide ? CROSSING : positiveSide ? POSITIVE : NEGATIVE;
            addEdge(contours, type, edge.get(0), edge.get(1), kind);
        }
    }

    private static void addEdge(Map<RenderType, Contours> groups, RenderType type, Vertex a, Vertex b, int sides) {
        if (a.position().distanceToSqr(b.position()) <= EPSILON * EPSILON) return;
        groups.computeIfAbsent(type, unused -> new Contours()).add(a, b, sides);
    }

    private static Vertex interpolate(Vertex a, Vertex b, double t) {
        Vertex nearest = t < 0.5 ? a : b;
        return new Vertex(a.position().lerp(b.position(), t), blendColor(a.color(), b.color(), t),
                (float) (a.u() + (b.u() - a.u()) * t), (float) (a.v() + (b.v() - a.v()) * t),
                nearest.overlay(), nearest.light(), a.normal().lerp(b.normal(), t).normalize());
    }

    private static int blendColor(int a, int b, double t) {
        if (a == b) return a;
        int color = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int from = a >>> shift & 255;
            int to = b >>> shift & 255;
            color |= (int) Math.round(from + (to - from) * t) << shift;
        }
        return color;
    }

    private record Edge(int a, int b) {
        static Edge of(int a, int b) {
            return a < b ? new Edge(a, b) : new Edge(b, a);
        }
    }

    private record Cell(long x, long y, long z) {
        static Cell of(Vec3 p) {
            return new Cell(Math.round(p.x / WELD), Math.round(p.y / WELD), Math.round(p.z / WELD));
        }
    }

    private static final class Contours {
        final List<Vertex> vertices = new ArrayList<>();
        final Map<Cell, Integer> welded = new HashMap<>();
        final Map<Edge, Integer> edges = new LinkedHashMap<>();

        void add(Vertex a, Vertex b, int flags) {
            int from = index(a);
            int to = index(b);
            if (from != to) edges.merge(Edge.of(from, to), flags, (left, right) -> left | right);
        }

        void copyEdgesTo(Contours other) {
            edges.forEach((edge, flags) -> other.add(vertices.get(edge.a), vertices.get(edge.b), flags));
        }

        int index(Vertex vertex) {
            Cell cell = Cell.of(vertex.position());
            Integer sameCell = welded.get(cell);
            if (sameCell != null) return sameCell;
            for (int x = -1; x <= 1; x++) {
                for (int y = -1; y <= 1; y++) {
                    for (int z = -1; z <= 1; z++) {
                        Integer nearby = welded.get(new Cell(cell.x + x, cell.y + y, cell.z + z));
                        if (nearby != null && vertices.get(nearby).position().distanceToSqr(vertex.position()) <= WELD * WELD) {
                            return nearby;
                        }
                    }
                }
            }
            int index = vertices.size();
            vertices.add(vertex);
            welded.put(cell, index);
            return index;
        }

        int cap(Vec3 point, Vec3 u, Vec3 v, Vec3 normal, List<Face> positive, List<Face> negative) {
            List<List<Integer>> neighbors = new ArrayList<>(vertices.size());
            for (int i = 0; i < vertices.size(); i++) neighbors.add(new ArrayList<>(2));
            edges.forEach((edge, flags) -> {
                if ((flags & CROSSING) != 0 || flags == (POSITIVE | NEGATIVE)) {
                    neighbors.get(edge.a).add(edge.b);
                    neighbors.get(edge.b).add(edge.a);
                }
            });

            // Prune open paths from e.g. capes and cutout sheets without spanning the gaps.
            var leaves = new java.util.ArrayDeque<Integer>();
            for (int i = 0; i < neighbors.size(); i++) {
                if (neighbors.get(i).size() == 1) leaves.add(i);
            }
            while (!leaves.isEmpty()) {
                int leaf = leaves.removeFirst();
                if (neighbors.get(leaf).size() != 1) continue;
                int neighbor = neighbors.get(leaf).removeFirst();
                List<Integer> next = neighbors.get(neighbor);
                next.remove(Integer.valueOf(leaf));
                if (next.size() == 1) leaves.add(neighbor);
            }

            int faces = 0;
            boolean[] seen = new boolean[vertices.size()];
            for (int i = 0; i < vertices.size(); i++) {
                if (seen[i] || neighbors.get(i).size() != 2) continue;
                List<FlatVertex> loop = new ArrayList<>();
                int previous = -1;
                int current = i;
                while (!seen[current] && neighbors.get(current).size() == 2) {
                    seen[current] = true;
                    if (loop.size() <= MAX_LOOP_VERTICES) {
                        Vertex source = vertices.get(current);
                        Vec3 delta = source.position().subtract(point);
                        Vec3 onPlane = source.position().subtract(normal.scale(delta.dot(normal)));
                        loop.add(new FlatVertex(onPlane, delta.dot(u), delta.dot(v), source.light()));
                    }
                    List<Integer> links = neighbors.get(current);
                    int next = links.get(0) != previous ? links.get(0) : links.get(1);
                    previous = current;
                    current = next;
                }
                if (current != i || loop.size() > MAX_LOOP_VERTICES) continue;
                List<Triangle> triangles = triangulate(loop);
                for (Triangle triangle : triangles) {
                    FlatVertex a = triangle.a;
                    FlatVertex b = triangle.b;
                    FlatVertex c = triangle.c;
                    Vec3 reverse = normal.scale(-1);
                    negative.add(new Face(null, List.of(a.vertex(normal), b.vertex(normal), c.vertex(normal))));
                    positive.add(new Face(null, List.of(a.vertex(reverse), c.vertex(reverse), b.vertex(reverse))));
                }
                faces += triangles.size();
            }
            return faces;
        }
    }

    private record FlatVertex(Vec3 position, double x, double y, int light) {
        Vertex vertex(Vec3 normal) {
            return new Vertex(position, CAP_COLOR, (float) x, (float) y, OverlayTexture.NO_OVERLAY, light, normal);
        }
    }

    private record Triangle(FlatVertex a, FlatVertex b, FlatVertex c) {}

    private static List<Triangle> triangulate(List<FlatVertex> input) {
        if (input.size() < 3) return List.of();
        List<FlatVertex> polygon = new ArrayList<>(input);
        double area = 0;
        for (int i = 0; i < polygon.size(); i++) {
            FlatVertex a = polygon.get(i);
            FlatVertex b = polygon.get((i + 1) % polygon.size());
            area += a.x * b.y - b.x * a.y;
        }
        if (Math.abs(area) < EPSILON * EPSILON) return List.of();
        if (area < 0) java.util.Collections.reverse(polygon);

        List<Triangle> triangles = new ArrayList<>(polygon.size() - 2);
        while (polygon.size() > 3) {
            boolean found = false;
            for (int i = 0; i < polygon.size(); i++) {
                int previous = (i + polygon.size() - 1) % polygon.size();
                int next = (i + 1) % polygon.size();
                FlatVertex a = polygon.get(previous);
                FlatVertex b = polygon.get(i);
                FlatVertex c = polygon.get(next);
                double turn = cross(a, b, c);
                if (Math.abs(turn) <= EPSILON * EPSILON
                        && (b.x - a.x) * (b.x - c.x) + (b.y - a.y) * (b.y - c.y) <= 0) {
                    polygon.remove(i);
                    found = true;
                    break;
                }
                if (turn <= EPSILON * EPSILON) continue;

                boolean clear = true;
                for (int j = 0; j < polygon.size(); j++) {
                    if (j == previous || j == i || j == next) continue;
                    FlatVertex p = polygon.get(j);
                    if (cross(a, b, p) >= 0 && cross(b, c, p) >= 0 && cross(c, a, p) >= 0) {
                        clear = false;
                        break;
                    }
                }
                if (clear) {
                    triangles.add(new Triangle(a, b, c));
                    polygon.remove(i);
                    found = true;
                    break;
                }
            }
            if (!found) return List.of();
        }
        FlatVertex a = polygon.get(0), b = polygon.get(1), c = polygon.get(2);
        if (cross(a, b, c) > EPSILON * EPSILON) triangles.add(new Triangle(a, b, c));
        return triangles;
    }

    private static double cross(FlatVertex a, FlatVertex b, FlatVertex c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }
}
