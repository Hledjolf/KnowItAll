package knowitall.rand;

/**
 * Reproducible randomness (MOD-FOLDER-STANDARD.md, "The portable subset"; SpellCrafter spell-format.md §7b): shifts
 * 13, 17, 5 on an unsigned 32-bit state. The seed comes from the adapter through a port.
 */
public final class XorShift32 {
    private int state;

    public XorShift32(long seed) {
        state = (int) seed;
        if (state == 0) throw new IllegalArgumentException("xorshift32 seed must not be 0");
    }

    /** The stream for independent roller {@code i}: seeded {@code seed XOR (0x9E3779B9 × (i + 1)) mod 2^32}. */
    public static XorShift32 stream(long seed, int i) {
        return new XorShift32(((int) seed) ^ (0x9E3779B9 * (i + 1)));
    }

    /** The next value, unsigned, 0 to 2^32 - 1. */
    public long next() {
        int x = state;
        x ^= x << 13;
        x ^= x >>> 17;
        x ^= x << 5;
        state = x;
        return x & 0xFFFFFFFFL;
    }

    /** A value in 0 .. bound - 1 (bound ≥ 1), by modulo. */
    public int below(int bound) {
        if (bound <= 0) throw new IllegalArgumentException("bound " + bound);
        return (int) (next() % bound);
    }
}
