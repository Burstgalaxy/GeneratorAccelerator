package dev.sixik.generator_accelerator.common.density.compiler.compiler.natives;

import dev.sixik.generator_accelerator.common.density.compiler.compiler.Al2gCompiler;
import dev.sixik.generator_accelerator.common.density.compiler.natives.DfcNativeBridge;
import org.junit.jupiter.api.Test;

import java.util.Random;

public class DfcBenchmarkTest {

    private static float evaluateVanillaJava(float x, float y, float z) {
        float val = (float) (Math.sqrt(Math.abs(x)) * 0.12f);
        if (x > 500.0f) {
            val = (float) (val + Math.floor(y * 0.05f) * 0.5f);
            if (y > 100.0f) {
                val = val * 1.5f;
            } else {
                val = val * 0.8f;
            }
        } else {
            val = (float) (val - Math.floor(z * 0.05f) * 0.3f);
            if (z < -500.0f) {
                val = val * 0.5f;
            } else {
                val = val * 1.2f;
            }
        }
        return val;
    }

    @Test
    public void runPerformanceBenchmark() {
        String javaSource = """
                package dev.sixik.generator_accelerator;
                public class NoiseEvaluator {
                    public static void evaluate_noise(float[] xs, float[] ys, float[] zs, float[] outs, int n) {
                        for (int i = 0; i < n; i++) {
                            float x = xs[i];
                            float y = ys[i];
                            float z = zs[i];
                
                            float x_abs = Math.abs(x);
                            float val = Math.sqrt(x_abs) * 0.12f;
                
                            if (x > 500.0f) {
                                float y_scaled = y * 0.05f;
                                float y_floor = Math.floor(y_scaled);
                                val = val + (y_floor * 0.5f);
                                if (y > 100.0f) {
                                      val = val * 1.5f;
                                } else {
                                      val = val * 0.8f;
                                }
                            } else {
                                float z_scaled = z * 0.05f;
                                float z_floor = Math.floor(z_scaled);
                                val = val - (z_floor * 0.3f);
                                if (z < -500.0f) {
                                      val = val * 0.5f;
                                } else {
                                      val = val * 1.2f;
                                }
                            }
                
                            outs[i] = val;
                        }
                    }
                }
                """;

        byte[] protoBytes = Al2gCompiler.compileJavaToProtobuf(javaSource);
        long kernelPointer = DfcNativeBridge.compileProtobufToCranelift(protoBytes);

        int iterations = 10_000_000;
        float[] xs = new float[iterations];
        float[] ys = new float[iterations];
        float[] zs = new float[iterations];
        float[] outsJava = new float[iterations];
        float[] outsJit = new float[iterations];

        Random random = new Random(42);
        for (int i = 0; i < iterations; i++) {
            xs[i] = (random.nextFloat() - 0.5f) * 2000.0f;
            ys[i] = (random.nextFloat() - 0.5f) * 256.0f;
            zs[i] = (random.nextFloat() - 0.5f) * 2000.0f;
        }


        long startJava = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            outsJava[i] = evaluateVanillaJava(xs[i], ys[i], zs[i]);
        }
        long endJava = System.nanoTime();
        double durationJava = (endJava - startJava) / 1_000_000.0;

        double sumJava = 0;
        for (float f : outsJava) sumJava += f;


        long startJit = System.nanoTime();
        DfcNativeBridge.executeCpuKernelBatch(kernelPointer, xs, ys, zs, outsJit, iterations);
        long endJit = System.nanoTime();
        double durationJit = (endJit - startJit) / 1_000_000.0;

        double sumJit = 0;
        for (float f : outsJit) sumJit += f;

        System.out.println("=== РЕЗУЛЬТАТЫ СРАВНЕНИЯ ПРОИЗВОДИТЕЛЬНОСТИ (СЛОЖНАЯ МАТЕМАТИКА) ===");
        System.out.printf("Число итераций: %,d%n", iterations);
        System.out.printf("Время выполнения Java: %.2f мс (Сумма: %.1f)%n", durationJava, sumJava);
        System.out.printf("Время выполнения JIT:  %.2f мс (Сумма: %.1f)%n", durationJit, sumJit);
        System.out.printf("Разница (JIT vs Java): %.2fx%n", durationJava / durationJit);
        System.out.println("=================================================================");
    }
}