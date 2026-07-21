package dev.sixik.generator_accelerator.common.surface_compiler.backend.bytecode;

import dev.sixik.generator_accelerator.common.surface_compiler.SurfaceCompilerConfig;
import dev.sixik.generator_accelerator.common.surface_compiler.backend.template.ShapeTemplateBackend;
import dev.sixik.generator_accelerator.common.surface_compiler.runtime.SurfaceCommitMode;
import dev.sixik.generator_accelerator.common.surface_compiler.runtime.SurfaceExecutionContext;
import dev.sixik.generator_accelerator.common.surface_compiler.runtime.SurfaceExecutionPlan;
import dev.sixik.generator_accelerator.common.surface_compiler.runtime.SurfaceTier;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Tier 0 backend gate. It refuses execution unless a caller provides an already
 * verified generated kernel and the plan is certified direct JIT.
 */
public final class DirectJitBackend {
    private final ShapeTemplateBackend templates = new ShapeTemplateBackend();

    public boolean canCompile(SurfaceExecutionPlan plan) {
        return SurfaceCompilerConfig.ENABLE_TIER0_DIRECT
                && plan != null
                && plan.tier() == SurfaceTier.CERTIFIED_DIRECT_JIT
                && plan.facts() != null
                && plan.facts().directWriteCertified()
                && plan.commitMode() == SurfaceCommitMode.DIRECT
                && this.templates.canUseDirectTemplate(plan.ir());
    }

    public GeneratedKernel compile(SurfaceExecutionPlan plan) {
        if (!canCompile(plan)) {
            return null;
        }
        BlockState constantState = constantState(plan);
        if (constantState == null) {
            return null;
        }

        return new DirectConstantKernel(constantState);
    }

    public boolean execute(GeneratedKernel kernel, SurfaceExecutionContext context) {
        return kernel != null && kernel.execute(context);
    }

    private static BlockState constantState(SurfaceExecutionPlan plan) {
        return plan == null ? null : new ShapeTemplateBackend().directConstantState(plan.ir());
    }


    private static final class DirectConstantKernel implements GeneratedKernel {
        private final BlockState state;

        DirectConstantKernel(BlockState state) {
            this.state = state;
        }

        @Override
        public boolean execute(SurfaceExecutionContext context) {
            return DirectWriteSupport.fillChunkDirect(context, this.state);
        }
    }
}