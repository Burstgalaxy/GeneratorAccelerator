package dev.sixik.generator_accelerator.math;

import net.minecraft.world.level.levelgen.RandomSupport;

public class SeedReverser {


    public static final long GOLDEN_RATIO_64 = -7046029254386353131L;
    public static final long SILVER_RATIO_64 = 0x6A09E667F3BCC909L; // 7640891576956012809L

    /**
     * Математически точная обратная функция для RandomSupport.mixStafford13(long).
     */
    public static long unmixStafford13(long l) {

        l ^= l >>> 31;
        l ^= l >>> 62;


        l *= 3573116690164977347L;


        l ^= l >>> 27;
        l ^= l >>> 54;


        l *= -7575587736534282103L;


        l ^= l >>> 30;
        l ^= l >>> 60;

        return l;
    }

    /**
     * Преобразует сгенерированный Seed128bit обратно в исходный long сид.
     */
    public static long seed128bitToLong(RandomSupport.Seed128bit seed128bit) {

        long m = unmixStafford13(seed128bit.seedLo());


        long originalSeed = m ^ SILVER_RATIO_64;


        long n = unmixStafford13(seed128bit.seedHi());
        long mFromHi = n - GOLDEN_RATIO_64;
        long seedFromHi = mFromHi ^ SILVER_RATIO_64;
        if (originalSeed != seedFromHi) {
            throw new IllegalStateException("Seed128bit is corrupted or not created from long!");
        }

        return originalSeed;
    }

    /**
     * Пытается преобразовать сгенерированный Seed128bit обратно в исходный long сид.
     * Возвращает null, если генератор был создан не из одиночного long (например, через MD5 или fork()).
     */
    public static Long tryGetOriginalSeed(RandomSupport.Seed128bit seed128bit) {
        long m = unmixStafford13(seed128bit.seedLo());
        long n = unmixStafford13(seed128bit.seedHi());


        if (n - m != GOLDEN_RATIO_64) {
            return null;
        }

        return m ^ SILVER_RATIO_64;
    }
}
