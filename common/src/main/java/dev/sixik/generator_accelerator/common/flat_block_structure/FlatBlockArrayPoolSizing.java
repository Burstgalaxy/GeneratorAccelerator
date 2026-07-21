package dev.sixik.generator_accelerator.common.flat_block_structure;

import dev.sixik.generator_accelerator.config.GAConfig;
import dev.sixik.generator_accelerator.config.GAConfigManager;

public final class FlatBlockArrayPoolSizing {
    private static final int SECTIONS_PER_WORKSPACE = 24;
    private static final int RAW_BLOCK_DATA_LENGTH = 4096;

    private static final int RAW_DIRTY_INDEX_LENGTH;
    private static final int RAW_BLOCK_DATA_POOL_MAX;
    private static final int RAW_DIRTY_INDEX_POOL_MAX;
    private static final int RAW_BLOCK_DATA_PREALLOC;
    private static final int RAW_DIRTY_INDEX_PREALLOC;
    private static final int PACK_STARTED_ONLY_AIR_BITS;

    static {
        GAConfig config = GAConfigManager.getConfigOrLoad().orElseGet(GAConfig::new);
        int processors = Math.max(1, Runtime.getRuntime().availableProcessors());

        int defaultRawMax = defaultRawPoolMax(processors, config.maxInFlightWorkspaces);
        RAW_BLOCK_DATA_POOL_MAX = Math.max(32, Integer.getInteger("ga.flatBlockArray.rawPoolMax", defaultRawMax));

        int defaultDirtyMax = Math.max(32, Math.min(256, RAW_BLOCK_DATA_POOL_MAX));
        RAW_DIRTY_INDEX_POOL_MAX = Math.max(32, Integer.getInteger("ga.flatBlockArray.rawDirtyPoolMax", defaultDirtyMax));

        RAW_DIRTY_INDEX_LENGTH = Math.max(32, Math.min(
                RAW_BLOCK_DATA_LENGTH,
                Integer.getInteger("ga.flatBlockArray.rawDirtyIndexCapacity", 256)
        ));

        RAW_BLOCK_DATA_PREALLOC = Math.max(0, Math.min(
                RAW_BLOCK_DATA_POOL_MAX,
                Integer.getInteger("ga.flatBlockArray.rawPoolPrealloc", Math.min(8, Math.max(0, RAW_BLOCK_DATA_POOL_MAX)))
        ));

        RAW_DIRTY_INDEX_PREALLOC = Math.max(0, Math.min(
                RAW_DIRTY_INDEX_POOL_MAX,
                Integer.getInteger("ga.flatBlockArray.rawDirtyPoolPrealloc", Math.min(8, Math.max(0, RAW_DIRTY_INDEX_POOL_MAX)))
        ));

        PACK_STARTED_ONLY_AIR_BITS = Math.max(4, Math.min(8,
                Integer.getInteger("ga.flatBlockArray.packStartedOnlyAirBits", 6)));
    }

    private FlatBlockArrayPoolSizing() {
    }

    public static int getRawDirtyIndexLength() {
        return RAW_DIRTY_INDEX_LENGTH;
    }

    public static int getRawBlockDataPoolMax() {
        return RAW_BLOCK_DATA_POOL_MAX;
    }

    public static int getRawDirtyIndexPoolMax() {
        return RAW_DIRTY_INDEX_POOL_MAX;
    }

    public static int getRawBlockDataPrealloc() {
        return RAW_BLOCK_DATA_PREALLOC;
    }

    public static int getRawDirtyIndexPrealloc() {
        return RAW_DIRTY_INDEX_PREALLOC;
    }

    public static int getPackStartedOnlyAirBits() {
        return PACK_STARTED_ONLY_AIR_BITS;
    }

    public static int defaultRawPoolMax() {
        GAConfig config = GAConfigManager.getConfigOrLoad().orElseGet(GAConfig::new);
        return defaultRawPoolMax(Runtime.getRuntime().availableProcessors(), config.maxInFlightWorkspaces);
    }

    public static int defaultRawPoolMax(int processors, int configuredMaxInFlightWorkspaces) {
        int safeProcessors = Math.max(1, processors);
        int maxInFlight = configuredMaxInFlightWorkspaces > 0
                ? configuredMaxInFlightWorkspaces
                : Math.max(1, safeProcessors / 2);
        long desired = (long) maxInFlight * SECTIONS_PER_WORKSPACE;
        return (int) Math.max(32L, Math.min(1024L, desired));
    }

    public static int defaultDirtyPoolMax(int rawPoolMax) {
        return Math.max(32, Math.min(256, rawPoolMax));
    }

    public static int defaultPrealloc(int poolMax) {
        return Math.min(8, Math.max(0, poolMax));
    }

    public static int defaultDirtyIndexCapacity() {
        return 256;
    }
}