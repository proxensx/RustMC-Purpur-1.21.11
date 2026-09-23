package pl.rustbuild.manager;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Must match RustWorldGen's GasStationLocator exactly: one site per world seed,
 * no player-dependent random roll and no cross-plugin runtime dependency.
 */
public final class GasStationLocator {
    private static final ConcurrentMap<Long, Site> CACHE = new ConcurrentHashMap<>();

    public record Site(int x, int z) {}

    private GasStationLocator() {}

    public static Site locate(long seed) {
        return CACHE.computeIfAbsent(seed, GasStationLocator::calculate);
    }

    private static Site calculate(long seed) {
        long h = mix64(seed ^ 0xB5297A4D2C6E93F1L);
        double angle = unit(mix64(h ^ 0xA0761D6478BD642FL)) * Math.PI * 2.0D;
        double distance = 1450.0D + unit(mix64(h ^ 0xE7037ED1A0B428DBL)) * 950.0D;
        int chunkX = (int) Math.round(Math.cos(angle) * distance / 16.0D);
        int chunkZ = (int) Math.round(Math.sin(angle) * distance / 16.0D);
        return new Site(chunkX * 16 + 8, chunkZ * 16 + 8);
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
