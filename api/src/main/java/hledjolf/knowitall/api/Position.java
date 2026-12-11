package hledjolf.knowitall.api;

/** A place in a world: the world's name and block coordinates. */
public final class Position {
    public final String world;
    public final double x;
    public final double y;
    public final double z;

    public Position(String world, double x, double y, double z) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
    }
}
