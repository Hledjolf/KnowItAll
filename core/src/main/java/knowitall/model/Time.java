package knowitall.model;

/** A moment: the world's tick and the wall-clock instant (epoch milliseconds), both from the adapter's clock port. */
public final class Time {
    public final long tick;
    public final long wall;

    public Time(long tick, long wall) {
        this.tick = tick;
        this.wall = wall;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Time && ((Time) o).tick == tick && ((Time) o).wall == wall;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(tick) * 31 + Long.hashCode(wall);
    }

    @Override
    public String toString() {
        return "t" + tick + "@" + wall;
    }
}
