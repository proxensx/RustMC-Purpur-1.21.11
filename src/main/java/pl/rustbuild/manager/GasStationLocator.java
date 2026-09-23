package pl.rustbuild.manager;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Exactly one gas station per world seed, selected IN A NATURAL DESERT.
 * Keep this class algorithmically identical to RustWorldGen's GasStationLocator.
 * The desert/noise check is self-contained so neither plugin depends on the
 * other's classloader, and locating it cannot recurse through pond generation.
 */
public final class GasStationLocator {
    private static final ConcurrentMap<Long, Site> CACHE = new ConcurrentHashMap<>();
    private static final long SITE_SALT = 0xB5297A4D2C6E93F1L;
    private static final int MAX_ATTEMPTS = 8192;

    public record Site(int x, int z) {}

    private GasStationLocator() {}

    public static Site locate(long seed) {
        return CACHE.computeIfAbsent(seed, GasStationLocator::calculate);
    }

    private static Site calculate(long seed) {
        long basis = mix64(seed ^ SITE_SALT);
        // Prefer a desert region that remains sandy beyond the whole monument
        // (station itself has a 121x101 terrain/blend footprint).
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            long h = mix64(basis ^ ((long) attempt * 0x9E3779B97F4A7C15L));
            double angle = unit(mix64(h ^ 0xA0761D6478BD642FL)) * Math.PI * 2.0D;
            double distance = 1500.0D
                    + unit(mix64(h ^ 0xE7037ED1A0B428DBL)) * 2800.0D;
            int cx = (int) Math.round(Math.cos(angle) * distance / 16.0D);
            int cz = (int) Math.round(Math.sin(angle) * distance / 16.0D);
            int x = cx * 16 + 8;
            int z = cz * 16 + 8;
            if (isNaturalDesert(seed, x, z)
                    && isNaturalDesert(seed, x - 75, z - 65)
                    && isNaturalDesert(seed, x + 75, z - 65)
                    && isNaturalDesert(seed, x - 75, z + 65)
                    && isNaturalDesert(seed, x + 75, z + 65)) {
                return new Site(x, z);
            }
        }
        // Unusually hostile seed: continue the SAME deterministic search for
        // a desert centre. Never silently put the gas station on green plains.
        for (int attempt = MAX_ATTEMPTS; attempt < MAX_ATTEMPTS * 4; attempt++) {
            long h = mix64(basis ^ ((long) attempt * 0x9E3779B97F4A7C15L));
            double angle = unit(mix64(h ^ 0xA0761D6478BD642FL)) * Math.PI * 2.0D;
            double distance = 1500.0D
                    + unit(mix64(h ^ 0xE7037ED1A0B428DBL)) * 2800.0D;
            int x = (int) Math.round(Math.cos(angle) * distance / 16.0D) * 16 + 8;
            int z = (int) Math.round(Math.sin(angle) * distance / 16.0D) * 16 + 8;
            if (isNaturalDesert(seed, x, z)) return new Site(x, z);
        }
        throw new IllegalStateException("No natural desert found for gas station, seed=" + seed);
    }

    /** Same broad climate and badlands split as TerrainSampler.isDesert. */
    private static boolean isNaturalDesert(long seed, int x, int z) {
        if ((long) x * x + (long) z * z <= 205L * 205L) return false;
        double climate = fractal(seed ^ 0x452821E638D01377L,
                x / 920.0D, z / 920.0D, 4, 2.0D, 0.54D);
        if (climate <= 0.30D) return false;
        double badlandsNoise = fractal(seed ^ 0x9B05688C2B3E6C1FL,
                x / 650.0D, z / 650.0D, 3, 2.0D, 0.52D);
        return badlandsNoise <= 0.42D;
    }

    /** Exact copy of RustWorldGen Noise2D.fractal/value, no Bukkit dependency. */
    private static double fractal(long seed, double x, double z,
                                  int octaves, double lacunarity, double gain) {
        double sum = 0.0D, amplitude = 1.0D, frequency = 1.0D, norm = 0.0D;
        for (int i = 0; i < octaves; i++) {
            sum += value(seed + i * 0x9E3779B97F4A7C15L,
                    x * frequency, z * frequency) * amplitude;
            norm += amplitude;
            amplitude *= gain;
            frequency *= lacunarity;
        }
        return norm == 0.0D ? 0.0D : sum / norm;
    }

    private static double value(long seed, double x, double z) {
        int x0 = floor(x), z0 = floor(z);
        int x1 = x0 + 1, z1 = z0 + 1;
        double tx = fade(x - x0), tz = fade(z - z0);
        double a = signed(seed, x0, z0), b = signed(seed, x1, z0);
        double c = signed(seed, x0, z1), d = signed(seed, x1, z1);
        return lerp(lerp(a, b, tx), lerp(c, d, tx), tz);
    }

    private static double signed(long seed, int x, int z) {
        long h = mix64(seed ^ ((long) x * 0x632BE59BD9B4E019L)
                ^ ((long) z * 0x9E3779B97F4A7C15L));
        return unit(h) * 2.0D - 1.0D;
    }

    private static int floor(double x) {
        int i = (int) x;
        return x < i ? i - 1 : i;
    }

    private static double fade(double x) {
        return x * x * x * (x * (x * 6.0D - 15.0D) + 10.0D);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unit(long value) {
        return (value >>> 11) * 0x1.0p-53;
    }
}
