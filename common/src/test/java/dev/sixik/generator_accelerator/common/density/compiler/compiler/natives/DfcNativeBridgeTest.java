package dev.sixik.generator_accelerator.common.density.compiler.compiler.natives;

import dev.sixik.generator_accelerator.common.density.compiler.compiler.Al2gCompiler;
import dev.sixik.generator_accelerator.common.density.compiler.natives.DfcNativeBridge;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

public class DfcNativeBridgeTest {

    @Test
    public void testCompileAndExecute() {
        String javaSource = """
                package dev.sixik.generator_accelerator;
                public class TempKernel {
                    public static void vector_add(float[] data) {
                        float a = data[0];
                        float b = data[1];
                        float result = a + b;
                        data[2] = result;
                    }
                }
                """;

        byte[] protoBytes = Al2gCompiler.compileJavaToProtobuf(javaSource);
        assertNotNull(protoBytes);
        assertTrue(protoBytes.length > 0);

        Assertions.assertTrue(DfcNativeBridge.isAvailable(), "Нативная библиотека не загружена!");

        long kernelPointer = DfcNativeBridge.compileProtobufToCranelift(protoBytes);
        assertNotEquals(0, kernelPointer, "Ошибка компиляции: получен нулевой указатель");

        ByteBuffer buffer = ByteBuffer.allocate(3 * 4);
        buffer.order(ByteOrder.nativeOrder());
        buffer.putFloat(0 * 4, 15.5f);
        buffer.putFloat(1 * 4, 10.25f);
        buffer.putFloat(2 * 4, 0.0f);

        byte[] inputData = buffer.array();


        byte[] resultBytes = DfcNativeBridge.executeCpuKernel(kernelPointer, inputData);
        assertNotNull(resultBytes);


        ByteBuffer resultBuffer = ByteBuffer.wrap(resultBytes).order(ByteOrder.nativeOrder());
        float finalResult = resultBuffer.getFloat(2 * 4);

        System.out.println("=== РЕЗУЛЬТАТ ВЕРИФИКАЦИИ JIT ===");
        System.out.println("Вход data[0]: 15.5");
        System.out.println("Вход data[1]: 10.25");
        System.out.println("Нативный JIT результат data[2]: " + finalResult);
        System.out.println("=================================");


        assertEquals(25.75f, finalResult, 0.0001f);
    }
}