package com.likeazusa2.dgmodules.client.render;

import codechicken.lib.render.CCModel;
import com.brandon3055.brandonscore.api.TechLevel;
import com.brandon3055.draconicevolution.client.render.item.RenderModularSword;

/** DE sword model whose blade meshes are stretched axially to match {@link ExecutionSwordPose}. */
final class ExecutionBladeModel extends RenderModularSword {
    ExecutionBladeModel() {
        super(TechLevel.CHAOTIC);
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
