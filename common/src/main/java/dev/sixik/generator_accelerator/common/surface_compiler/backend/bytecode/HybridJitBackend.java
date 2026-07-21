package dev.sixik.generator_accelerator.common.surface_compiler.backend.bytecode;

import dev.sixik.generator_accelerator.common.surface_compiler.SurfaceCompilerConfig;
import dev.sixik.generator_accelerator.common.surface_compiler.backend.interpreter.MaskInterpreterBackend;
import dev.sixik.generator_accelerator.common.surface_compiler.runtime.SurfaceExecutionContext;
import dev.sixik.generator_accelerator.common.surface_compiler.runtime.SurfaceExecutionPlan;
import dev.sixik.generator_accelerator.common.surface_compiler.runtime.SurfaceTier;

/**
 * Guarded Tier 1 backend gate for read-only adapter-assisted kernels.
 */
public final class HybridJitBackend {
    private final MaskInterpreterBackend interpreter = new MaskInterpreterBackend();

    public boolean canCompile(SurfaceExecutionPlan plan) {
        return SurfaceCompilerConfig.ENABLE_TIER1_HYBRID
                && plan != null
                && plan.tier() == SurfaceTier.GUARDED_HYBRID_JIT
                && plan.facts() != null
                && plan.facts().safeForHybrid()
                && this.interpreter.canExecute(plan);
    }

    public GeneratedKernel compile(SurfaceExecutionPlan plan) {
        if (!canCompile(plan)) {
            return null;
        }

        return new HybridConstantKernel(plan);
    }

    public boolean execute(GeneratedKernel kernel, SurfaceExecutionContext context) {
        return kernel != null && kernel.execute(context);
    }


    private static final class HybridConstantKernel implements GeneratedKernel {
        private final SurfaceExecutionPlan plan;

        HybridConstantKernel(SurfaceExecutionPlan plan) {
            this.plan = plan;
        }

        @Override
        public boolean execute(SurfaceExecutionContext context) {
            return HybridKernelSupport.execute(this.plan, context);
        }
    }
}