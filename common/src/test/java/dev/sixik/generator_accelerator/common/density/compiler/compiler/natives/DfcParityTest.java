package dev.sixik.generator_accelerator.common.density.compiler.compiler.natives;

import dev.sixik.generator_accelerator.common.density.compiler.compiler.Al2gCompiler;
import dev.sixik.generator_accelerator.common.density.compiler.natives.DfcNativeBridge;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

public class DfcParityTest {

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
    public void verifyNumbersParity() {
        String javaSource = """
                package dev.sixik.generator_accelerator;
                public class NoiseEvaluator {
                    public static void evaluate_noise(float[] data) {
                        float x = data[0];
                        float y = data[1];
                        float z = data[2];
                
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
                
                        data[3] = val;
                    }
                }
                """;

        byte[] protoBytes = Al2gCompiler.compileJavaToProtobuf(javaSource);
        assertNotNull(protoBytes);

        assertTrue(DfcNativeBridge.isAvailable());
        long kernelPointer = DfcNativeBridge.compileProtobufToCranelift(protoBytes);
        assertNotEquals(0, kernelPointer);

        Random random = new Random(42);
        ByteBuffer buffer = ByteBuffer.allocate(4 * 4).order(ByteOrder.nativeOrder());

        for (int i = 0; i < 10000; i++) {
            float x = (random.nextFloat() - 0.5f) * 2000.0f;
            float y = (random.nextFloat() - 0.5f) * 256.0f;
            float z = (random.nextFloat() - 0.5f) * 2000.0f;

            float expectedResult = evaluateVanillaJava(x, y, z);

            buffer.putFloat(0 * 4, x);
            buffer.putFloat(1 * 4, y);
            buffer.putFloat(2 * 4, z);
            buffer.putFloat(3 * 4, 0.0f);

            byte[] resultBytes = DfcNativeBridge.executeCpuKernel(kernelPointer, buffer.array());
            ByteBuffer resultBuffer = ByteBuffer.wrap(resultBytes).order(ByteOrder.nativeOrder());
            float actualResult = resultBuffer.getFloat(3 * 4);

            assertEquals(expectedResult, actualResult, 0.001f);
        }
        System.out.println("Паритет вычислений успешно пройден для 10 000 уникальных точек координат!");
    }
}