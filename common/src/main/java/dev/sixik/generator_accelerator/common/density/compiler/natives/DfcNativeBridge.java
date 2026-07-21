package dev.sixik.generator_accelerator.common.density.compiler.natives;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public final class DfcNativeBridge {

    private static final boolean LIB_OK;
    private static final int CPU_AVX2;
    private static final double[] EMPTY_DOUBLES = new double[0];
    private static final ThreadLocal<double[]> SLAB_SLOT_PACKED_SCRATCH =
            ThreadLocal.withInitial(() -> EMPTY_DOUBLES);

    static {
        boolean ok = false;
        try {
            String os = System.getProperty("os.name").toLowerCase();
            String libName;
            String suffix;
            if (os.contains("win")) {
                libName = "gpu_backend.dll";
                suffix = ".dll";
            } else if (os.contains("mac")) {
                libName = "libgpu_backend.dylib";
                suffix = ".dylib";
            } else {
                libName = "libgpu_backend.so";
                suffix = ".so";
            }
            InputStream is = DfcNativeBridge.class.getResourceAsStream("/natives/" + libName);
            if (is != null) {
                File tempLib = File.createTempFile("gpu_backend_", suffix);
                tempLib.deleteOnExit();
                Files.copy(is, tempLib.toPath(), StandardCopyOption.REPLACE_EXISTING);
                System.load(tempLib.getAbsolutePath());
                ok = true;
            } else {
                File localFile = new File("common/src/main/resources/natives/" + libName);
                if (!localFile.exists()) {
                    localFile = new File("src/main/resources/natives/" + libName);
                }
                if (!localFile.exists()) {
                    localFile = new File("common/natives/" + libName);
                }
                if (localFile.exists()) {
                    System.load(localFile.getAbsolutePath());
                    ok = true;
                } else {
                    System.loadLibrary("gpu_backend");
                    ok = true;
                }
            }
        } catch (Throwable e) {
            e.printStackTrace();
            ok = false;
        }
        LIB_OK = ok;
        CPU_AVX2 = 0;
    }

    private DfcNativeBridge() {
    }

    public static boolean isAvailable() {
        return LIB_OK;
    }

    public static boolean hasAvx2() {
        return LIB_OK && (CPU_AVX2 & 1) != 0;
    }

    public static boolean useAvx2Path() {
        return hasAvx2();
    }

    public static Throwable nativeLoadError() {
        return null;
    }

    public static native long compileProtobufToCranelift(byte[] protobufBytes);

    public static native byte[] executeCpuKernel(long kernelPointer, byte[] dataArray);

    public static native long allocNormalNoiseStack(double valueFactor, int n0, double scale0, double[] in0,
                                                    double[] amp0, byte[] perm0, double[] orig0, int n1, double scale1,
                                                    double[] in1, double[] amp1, byte[] perm1, double[] orig1);

    public static native void releaseNormalNoiseStack(long handle);

    public static native double normalNoiseStackSample1(long handle, double cx, double cy, double cz);

    public static native void normalNoiseStackBatch(long handle, double[] xs, double[] ys, double[] zs,
                                                    double[] outs, int n, boolean useAvx2);

    public static native long allocBlendedSpec(double[] doubles6, byte[] mainPerm, double[] mainOrig, byte[] minPerm,
                                               double[] minOrig, byte[] maxPerm, double[] maxOrig, byte[] mainPresent,
                                               byte[] minPresent, byte[] maxPresent);

    public static native void releaseBlendedSpec(long handle);

    public static native double blendedNoiseSample1(long handle, double bx, double by, double bz);

    public static native void blendedNoiseBatch(long handle, double[] xs, double[] ys, double[] zs, double[] outs,
                                                int n, boolean useAvx2);

    public static final int SLAB_LAYOUT_Y_HOIST = 0;
    public static final int SLAB_LAYOUT_XZ_HOIST = 1;

    public static void slabInnerEval(byte[] bytecode, double[] constants, double[][] slotRows, int firstNoiseBlockX,
                                     int firstNoiseBlockZ, int blockY, int cellWidth,
                                     int slabLayout, int columnXi, int columnZi, int columnCellHeight,
                                     double hoistValue, double[] out, int n) {
        if (!LIB_OK || bytecode == null || bytecode.length == 0 || out == null || n <= 0 || slotRows == null) {
            return;
        }
        if (constants == null) {
            constants = EMPTY_DOUBLES;
        }
        int slotCount = slotRows.length;
        double[] packedRows = packSlabSlotRows(slotRows, slotCount, n);
        nativeSlabInnerEval(bytecode, constants, packedRows, slotCount, firstNoiseBlockX, firstNoiseBlockZ, blockY, cellWidth,
                slabLayout, columnXi, columnZi, columnCellHeight, hoistValue, out, n);
    }

    private static double[] packSlabSlotRows(double[][] slotRows, int slotCount, int rowLength) {
        int needed = slotCount * rowLength;
        double[] packed = SLAB_SLOT_PACKED_SCRATCH.get();
        if (packed.length < needed) {
            int capacity = Math.max(64, packed.length);
            while (capacity < needed && capacity < (Integer.MAX_VALUE >>> 1)) {
                capacity <<= 1;
            }
            if (capacity < needed) {
                capacity = needed;
            }
            packed = new double[capacity];
            SLAB_SLOT_PACKED_SCRATCH.set(packed);
        }
        for (int slot = 0; slot < slotCount; slot++) {
            double[] row = slotRows[slot];
            if (row == null || row.length < rowLength) {
                throw new IllegalArgumentException("slotRows[" + slot + "] is null or shorter than " + rowLength);
            }
            System.arraycopy(row, 0, packed, slot * rowLength, rowLength);
        }
        return packed;
    }

    private static native void nativeSlabInnerEval(byte[] bytecode, double[] constants, double[] packedSlotRows, int slotCount,
                                                   int firstNoiseBlockX, int firstNoiseBlockZ, int blockY, int cellWidth,
                                                   int slabLayout, int columnXi, int columnZi, int columnCellHeight,
                                                   double hoistValue, double[] out, int n);

    public static native void executeCpuKernelBatch(long kernelPointer, float[] xs, float[] ys, float[] zs, float[] outs, int n);
}