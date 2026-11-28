package com.likeazusa2.dgmodules.client.render;

import com.likeazusa2.dgmodules.DGModules;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.slf4j.Logger;

import java.io.IOException;

/**
 * Original, client-only material for procedurally generated execution-cut caps.
 *
 * <p>The cut mesh already carries stable planar UVs (in blocks) and the cap
 * triangles are opaque. This material only replaces the white fallback on
 * those triangles; captured equipment faces continue through their original
 * render layers.</p>
 */
@EventBusSubscriber(modid = DGModules.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class ExecutionChaosMaterial {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation SHADER_ID =
            ResourceLocation.fromNamespaceAndPath(DGModules.MODID, "execution_cut_chaos");
    private static final int CAP_BUFFER_SIZE = 4096;

    private static volatile ShaderInstance shader;
    private static RenderType capType;

    private ExecutionChaosMaterial() {}

    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) {
        shader = null;
        try {
            event.registerShader(new ShaderInstance(
                    event.getResourceProvider(),
                    SHADER_ID,
                    DefaultVertexFormat.POSITION_TEX
            ), loaded -> shader = loaded);
        } catch (IOException exception) {
            LOGGER.warn("Unable to load the execution cut chaos shader; using opaque cap fallback", exception);
        }
    }

    /** Returns the dedicated cap type only after the shader has compiled. */
    static RenderType capType() {
        if (shader == null) return null;
        if (capType == null) {
            capType = RenderType.create(
                    "dgmodules:execution_cut_chaos",
                    DefaultVertexFormat.POSITION_TEX,
                    VertexFormat.Mode.TRIANGLES,
                    CAP_BUFFER_SIZE,
                    false,
                    false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(ExecutionChaosMaterial::currentShader))
                            .setTextureState(RenderStateShard.NO_TEXTURE)
                            .setTransparencyState(RenderStateShard.NO_TRANSPARENCY)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setCullState(RenderStateShard.CULL)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .setOverlayState(RenderStateShard.NO_OVERLAY)
                            .setWriteMaskState(RenderStateShard.COLOR_DEPTH_WRITE)
                            .createCompositeState(false)
            );
        }
        return capType;
    }

    static void setTime(float seconds) {
        ShaderInstance current = shader;
        if (current == null) return;
        Uniform time = current.getUniform("u_Time");
        if (time != null) time.set(seconds);
    }

    private static ShaderInstance currentShader() {
        return shader;
    }
}
