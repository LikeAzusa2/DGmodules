package com.likeazusa2.dgmodules.client.render;

import codechicken.lib.render.CCModel;
import com.brandon3055.brandonscore.api.TechLevel;
import com.brandon3055.draconicevolution.client.render.item.RenderModularSword;

/** DE sword model whose blade meshes are stretched axially to match {@link ExecutionSwordPose}. */
final class ExecutionBladeModel extends RenderModularSword {
    ExecutionBladeModel() {
        super(TechLevel.CHAOTIC);
    }

    /** The same RGB palette the DE blade shader uses, without changing its shader uniforms. */
    static int trailColor() {
        float[] color = baseColours[TechLevel.CHAOTIC.index];
        return Math.round(color[0] * 255) << 16 | Math.round(color[1] * 255) << 8 | Math.round(color[2] * 255);
    }

    /** Blend the blade palette toward white for the energy core and speed flecks. */
    static int trailColor(float whiteMix) {
        int base = trailColor();
        int r = base >> 16 & 255, g = base >> 8 & 255, b = base & 255;
        return Math.round(r + (255 - r) * whiteMix) << 16
                | Math.round(g + (255 - g) * whiteMix) << 8
                | Math.round(b + (255 - b) * whiteMix);
    }

    // The base model factories are called once with private copies of the blade meshes only.
    @Override
    protected ToolPart materialPart(CCModel model) {
        return super.materialPart(extend(model));
    }

    @Override
    protected ToolPart gemPart(CCModel model) {
        return super.gemPart(extend(model));
    }

    @Override
    protected ToolPart tracePart(CCModel model) {
        return super.tracePart(extend(model));
    }

    @Override
    protected ToolPart bladePart(CCModel model) {
        return super.bladePart(extend(model));
    }

    /** All blade meshes lie at or below the blade root, so a uniform axial stretch needs no clamping. */
    private static CCModel extend(CCModel model) {
        for (var vertex : model.verts) {
            vertex.vec.z = ExecutionSwordPose.extendBladeZ(vertex.vec.z);
        }
        return model.computeNormals();
    }
}
