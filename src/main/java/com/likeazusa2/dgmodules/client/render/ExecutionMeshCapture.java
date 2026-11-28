package com.likeazusa2.dgmodules.client.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A CPU buffer for the renderer's already-posed, entity-relative geometry. */
final class ExecutionMeshCapture implements MultiBufferSource {
    private static final int VERTEX_LIMIT = 32_768;
    private final Map<RenderType, Consumer> layers = new LinkedHashMap<>();
    private final List<ExecutionCutMesh.Face> faces = new ArrayList<>();
    private final VertexConsumer discard = new Consumer(null, 0);
    private int vertexCount;
    private boolean invalid;

    @Override
    public VertexConsumer getBuffer(RenderType type) {
        if (type.format() != DefaultVertexFormat.NEW_ENTITY && type.format() != DefaultVertexFormat.BLOCK) {
            return discard; // Outlines, names, leashes and glint are separate effects.
        }
        int verticesPerFace = switch (type.mode()) {
            case QUADS -> 4;
            case TRIANGLES -> 3;
            default -> 0;
        };
        return verticesPerFace == 0 ? discard : layers.computeIfAbsent(type, key -> new Consumer(key, verticesPerFace));
    }

    List<ExecutionCutMesh.Face> finish() {
        if (invalid) return List.of();
        for (Consumer layer : layers.values()) {
            layer.finishVertex();
            if (invalid || !layer.face.isEmpty()) return List.of();
        }
        return faces;
    }

    private final class Consumer implements VertexConsumer {
        private final RenderType type;
        private final int verticesPerFace;
        private final List<ExecutionCutMesh.Vertex> face;
        private boolean hasVertex;
        private float x, y, z, u, v, nx, ny, nz;
        private int color, overlay, light;

        Consumer(RenderType type, int verticesPerFace) {
            this.type = type;
            this.verticesPerFace = verticesPerFace;
            face = new ArrayList<>(verticesPerFace);
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            if (type == null || invalid) return this;
            finishVertex();
            if (++vertexCount > VERTEX_LIMIT || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
                invalid = true;
                return this;
            }
            this.x = x;
            this.y = y;
            this.z = z;
            u = v = nx = ny = nz = 0;
            color = -1;
            overlay = OverlayTexture.NO_OVERLAY;
            light = 0;
            hasVertex = true;
            return this;
        }

        void finishVertex() {
            if (!hasVertex || invalid) return;
            hasVertex = false;
            face.add(new ExecutionCutMesh.Vertex(new Vec3(x, y, z), color, u, v, overlay, light, new Vec3(nx, ny, nz)));
            if (face.size() == verticesPerFace) {
                faces.add(new ExecutionCutMesh.Face(type, List.copyOf(face)));
                face.clear();
            }
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            color = (alpha & 255) << 24 | (red & 255) << 16 | (green & 255) << 8 | blue & 255;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            this.u = u;
            this.v = v;
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            // A hit flash captured at death must not tint the frozen mesh for its whole lifetime.
            overlay = OverlayTexture.pack(u, v == OverlayTexture.v(true) ? OverlayTexture.v(false) : v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            light = (u & 65535) | v << 16;
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            nx = x;
            ny = y;
            nz = z;
            return this;
        }
    }
}
