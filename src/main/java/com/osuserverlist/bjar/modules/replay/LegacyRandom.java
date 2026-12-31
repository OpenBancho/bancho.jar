package com.osuserverlist.bjar.modules.replay;

/** The random numbers of osu!, which decide where some objects of catch land. The same seed gives the same map for everybody. */
final class LegacyRandom {

    private int x;
    private int y = 842502087;
    private int z = (int) 3579807591L;
    private int w = 273326509;
    private int bits;
    private int used = 32;

    LegacyRandom(int seed) {
        x = seed;
    }

    private int next() {
        int t = x ^ (x << 11);
        x = y;
        y = z;
        z = w;
        w = w ^ (w >>> 19) ^ t ^ (t >>> 8);
        return w;
    }

    double nextDouble() {
        return 4.656612873077393E-10 * (0x7FFFFFFF & next());
    }

    int next(double low, double high) {
        return (int) (low + nextDouble() * (high - low));
    }

    boolean nextBool() {
        if (used == 32) {
            bits = next();
            used = 1;
        } else {
            used++;
            bits >>>= 1;
        }
        return (bits & 1) == 1;
    }
}
