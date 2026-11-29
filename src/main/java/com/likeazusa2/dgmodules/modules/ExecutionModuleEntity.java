package com.likeazusa2.dgmodules.modules;

import com.brandon3055.draconicevolution.api.modules.Module;
import com.brandon3055.draconicevolution.api.modules.data.NoData;
import com.brandon3055.draconicevolution.api.modules.lib.ModuleEntity;
import com.brandon3055.draconicevolution.api.config.BooleanProperty;
import com.brandon3055.draconicevolution.api.config.ConfigProperty;
import com.brandon3055.draconicevolution.api.config.IntegerProperty;
import com.brandon3055.draconicevolution.api.modules.lib.ModuleContext;
import com.brandon3055.brandonscore.api.power.IOPStorage;
import com.brandon3055.draconicevolution.api.modules.lib.StackModuleContext;
import codechicken.lib.gui.modular.elements.GuiElement;
import codechicken.lib.gui.modular.lib.GuiRender;
import com.likeazusa2.dgmodules.ModContent;
import com.likeazusa2.dgmodules.logic.EnergySaverLogic;
import com.brandon3055.draconicevolution.init.DEModules;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerPlayer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** Active-slash uses and cooldown travel with this module, including when it is removed. */
public class ExecutionModuleEntity extends ModuleEntity<NoData> {

    private Optional<BooleanProperty> activeSlashEnabled = Optional.empty();
    private ExecutionSlashState slashState = ExecutionSlashState.EMPTY;
    private ExecutionTargetRules targetRules = ExecutionTargetRules.DEFAULT;
    public static final String TARGET_CONFIG_PROPERTY = "dgmodules_execution_targets";
    // Native property discovery supplies the row; the client replaces its editor with a gear.
    private final IntegerProperty targetConfig = createTargetConfig();

    public static final Codec<ExecutionModuleEntity> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            DEModules.codec().fieldOf("module").forGetter(entity -> (Module<?>) entity.getModule()),
            Codec.INT.fieldOf("gridx").forGetter(ModuleEntity::getGridX),
            Codec.INT.fieldOf("gridy").forGetter(ModuleEntity::getGridY),
            BooleanProperty.CODEC.optionalFieldOf("active_slash_enabled").forGetter(e -> e.activeSlashEnabled.map(BooleanProperty::copy)),
            ExecutionSlashState.CODEC.optionalFieldOf("slash_state", ExecutionSlashState.EMPTY).forGetter(e -> e.slashState),
            ExecutionTargetRules.CODEC.optionalFieldOf("target_rules", ExecutionTargetRules.DEFAULT).forGetter(e -> e.targetRules)
    ).apply(instance, (module, x, y, enabled, state, rules) -> {
        ExecutionModuleEntity entity = new ExecutionModuleEntity((Module<NoData>) module, x, y);
        entity.activeSlashEnabled = enabled;
        entity.slashState = state;
        entity.targetRules = rules;
        entity.attachListener();
        return entity;
    }));

    public static final StreamCodec<RegistryFriendlyByteBuf, ExecutionModuleEntity> STREAM_CODEC =
            StreamCodec.composite(
                    DEModules.streamCodec(), entity -> (Module<?>) entity.getModule(),
                    ByteBufCodecs.INT, ModuleEntity::getGridX,
                    ByteBufCodecs.INT, ModuleEntity::getGridY,
                    ByteBufCodecs.optional(BooleanProperty.STREAM_CODEC), e -> e.activeSlashEnabled.map(BooleanProperty::copy),
                    ExecutionSlashState.STREAM_CODEC, e -> e.slashState,
                    ExecutionTargetRules.STREAM_CODEC, e -> e.targetRules,
                    (module, x, y, enabled, state, rules) -> {
                        ExecutionModuleEntity entity = new ExecutionModuleEntity((Module<NoData>) module, x, y);
                        entity.activeSlashEnabled = enabled;
                        entity.slashState = state;
                        entity.targetRules = rules;
                        entity.attachListener();
                        return entity;
                    }
            );

    public ExecutionModuleEntity(Module<NoData> module) {
        super(module);
    }

    public ExecutionModuleEntity(Module<NoData> module, int gridX, int gridY) {
        super(module, gridX, gridY);
    }

    @Override
    public ModuleEntity<?> copy() {
        ExecutionModuleEntity copy = new ExecutionModuleEntity((Module<NoData>) module, getGridX(), getGridY());
        copy.activeSlashEnabled = activeSlashEnabled.map(BooleanProperty::copy);
        copy.slashState = slashState;
        copy.targetRules = targetRules;
        copy.attachListener();
        return copy;
    }

    @Override
    public void getEntityProperties(List<ConfigProperty> properties) {
        properties.add(getOrCreateActiveSlashEnabled());
        properties.add(targetConfig);
    }

    private static IntegerProperty createTargetConfig() {
        IntegerProperty property = new IntegerProperty(TARGET_CONFIG_PROPERTY,
                Component.translatable("item_prop.dgmodules.execution_targets"), 0).range(0, 0);
        property.setToolTip(() -> Component.translatable("gui.dgmodules.execution_targets.open_hint"));
        return property;
    }

    public ExecutionTargetRules getTargetRules() {
        return targetRules;
    }

    public void setTargetRules(ExecutionTargetRules rules) {
        if (!targetRules.equals(rules)) {
            targetRules = Objects.requireNonNull(rules);
            markDirty();
        }
    }

    private BooleanProperty getOrCreateActiveSlashEnabled() {
        return activeSlashEnabled.orElseGet(() -> {
            BooleanProperty property = new BooleanProperty("active_slash_enabled",
                    Component.translatable("item_prop.dgmodules.active_slash"), true);
            property.setChangeListener(stack -> {
                stack.set(ModContent.EXECUTION_ENABLED.get(), property.copy());
                markDirty();
            });
            activeSlashEnabled = Optional.of(property);
            return property;
        });
    }

    private void attachListener() {
        activeSlashEnabled.ifPresent(property -> property.setChangeListener(stack -> {
            stack.set(ModContent.EXECUTION_ENABLED.get(), property.copy());
            markDirty();
        }));
    }

    public boolean isActiveSlashEnabled() {
        return getOrCreateActiveSlashEnabled().getValue();
    }

    public ExecutionSlashState getSlashState() {
        return slashState;
    }

    public boolean canStartSlash(IOPStorage energy) {
        return isActiveSlashEnabled() && energy != null && slashState.canStart(energy.getOPStored());
    }

    public boolean tryReleaseSlash(IOPStorage energy, long chargeTicks, long gameTick) {
        advanceSlashState(gameTick);
        if (!isActiveSlashEnabled() || energy == null || !slashState.canRelease(chargeTicks, energy.getOPStored())) return false;
        // DE sword ports are receive-only; modules spend internally, just like UndyingEntity.
        long paid = EnergySaverLogic.payExact(energy, ExecutionSlashState.ENERGY_COST);
        if (paid != ExecutionSlashState.ENERGY_COST) {
            if (paid > 0) energy.modifyEnergyStored(paid);
            return false;
        }
        slashState = slashState.released(gameTick);
        markDirty();
        return true;
    }

    @Override
    public void tick(ModuleContext context) {
        if (!(context instanceof StackModuleContext stackContext)
                || !(stackContext.getEntity() instanceof ServerPlayer player)) return;
        advanceSlashState(player.serverLevel().getGameTime());
    }

    private void advanceSlashState(long gameTick) {
        ExecutionSlashState next = slashState.tick(gameTick);
        if (!next.equals(slashState)) {
            slashState = next;
            markDirty();
        }
    }

    @Override
    public void renderModule(GuiElement<?> parent, GuiRender render, int x, int y, int width, int height,
                             double mouseX, double mouseY, boolean selected, float partialTicks) {
        super.renderModule(parent, render, x, y, width, height, mouseX, mouseY, selected, partialTicks);
        String count = slashState.uses() + "/" + ExecutionSlashState.MAX_USES;
        if (slashState.uses() == ExecutionSlashState.MAX_USES && slashState.cooldownTicks() == 0) {
            drawExecutionBackgroundString(render, count, x + width / 2F, y + height / 2F - 4,
                    0, 0x80010000, 1, false, true);
            return;
        }
        double progress;
        int remaining;
        if (slashState.cooldownTicks() > 0) {
            remaining = slashState.cooldownTicks();
            progress = 1D - remaining / (double) ExecutionSlashState.COOLDOWN_TICKS;
        } else {
            remaining = slashState.uses() == ExecutionSlashState.MAX_USES ? 0
                    : ExecutionSlashState.RECOVERY_TICKS - slashState.recoveryTicks();
            progress = remaining == 0 ? 1D : slashState.recoveryTicks() / (double) ExecutionSlashState.RECOVERY_TICKS;
        }
        drawChargeProgressCompatible(render, x, y, width, height, progress,
                count, remaining == 0 ? null : String.format(Locale.ROOT, "%.1fs", remaining / 20D));
    }

    private void drawChargeProgressCompatible(GuiRender render, int x, int y, int width, int height,
                                             double progress, String label, String remaining) {
        Method method = RenderCompatibility.DRAW_CHARGE_PROGRESS;
        if (method != null) {
            Class<?>[] parameterTypes = method.getParameterTypes();
            try {
                method.invoke(this, render, x, y, width, height, progress,
                        adaptText(parameterTypes[6], label), adaptText(parameterTypes[7], remaining));
                return;
            } catch (IllegalAccessException exception) {
                // Fall back to the local renderer if a future DE release restricts this helper.
            } catch (InvocationTargetException exception) {
                Throwable cause = exception.getCause();
                if (cause instanceof RuntimeException runtimeException) throw runtimeException;
                if (cause instanceof Error error) throw error;
                throw new IllegalStateException("Failed to render execution module progress", cause);
            }
        }

        double clampedProgress = Math.max(0D, Math.min(1D, progress));
        render.fill(x, y + height - 2, width, 2, 0xFF202020);
        render.fill(x, y + height - 2, width * clampedProgress, 2, 0xFFAA55FF);
        String display = remaining == null ? label : label + " " + remaining;
        drawExecutionBackgroundString(render, display, x + width / 2F, y + height / 2F - 4,
                0, 0x80010000, 1, false, true);
    }

    private static Object adaptText(Class<?> parameterType, String value) {
        if (parameterType == Component.class) {
            return value == null ? null : Component.literal(value);
        }
        return value;
    }

    private static void drawExecutionBackgroundString(GuiRender render, String text, float x, float y,
                                                      int textColor, int backgroundColor, int padding,
                                                      boolean shadow, boolean centered) {
        int textWidth = render.font().width(text);
        float textX = centered ? x - textWidth / 2F : x;
        render.rect(textX - padding, y - padding, textWidth + padding * 2, 7 + padding * 2, backgroundColor);
        render.drawString(text, textX, y, textColor, shadow);
    }

    private static final class RenderCompatibility {
        private static final Method DRAW_CHARGE_PROGRESS = findDrawChargeProgress();

        private static Method findDrawChargeProgress() {
            for (Method method : ModuleEntity.class.getDeclaredMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (method.getName().equals("drawChargeProgress") && parameters.length == 8
                        && parameters[0] == GuiRender.class
                        && parameters[1] == int.class && parameters[2] == int.class
                        && parameters[3] == int.class && parameters[4] == int.class
                        && parameters[5] == double.class
                        && isTextParameter(parameters[6]) && isTextParameter(parameters[7])
                        && method.trySetAccessible()) {
                    return method;
                }
            }
            return null;
        }

        private static boolean isTextParameter(Class<?> type) {
            return type == String.class || type == Component.class;
        }
    }

    @Override
    public void saveEntityToStack(ItemStack stack, ModuleContext context) {
        stack.set(ModContent.EXECUTION_ENABLED.get(), getOrCreateActiveSlashEnabled().copy());
        stack.set(ModContent.EXECUTION_SLASH_STATE.get(), slashState);
        stack.set(ModContent.EXECUTION_TARGET_RULES.get(), targetRules);
    }

    @Override
    public void loadEntityFromStack(ItemStack stack, ModuleContext context) {
        BooleanProperty property = stack.get(ModContent.EXECUTION_ENABLED.get());
        activeSlashEnabled = property == null ? Optional.empty() : Optional.of(property.copy());
        slashState = stack.getOrDefault(ModContent.EXECUTION_SLASH_STATE.get(), ExecutionSlashState.EMPTY);
        targetRules = stack.getOrDefault(ModContent.EXECUTION_TARGET_RULES.get(), ExecutionTargetRules.DEFAULT);
        attachListener();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ExecutionModuleEntity entity && super.equals(other)
                && slashState.equals(entity.slashState) && targetRules.equals(entity.targetRules);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), slashState, targetRules);
    }
}
