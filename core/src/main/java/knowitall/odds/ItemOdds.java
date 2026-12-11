package knowitall.odds;

/** Exact odds for one item from one gathering event: the chance of at least one, the mean count, the range. */
public final class ItemOdds {
    public final String item;
    public final double chance;
    public final double mean;
    public final int min;
    public final int max;

    public ItemOdds(String item, double chance, double mean, int min, int max) {
        this.item = item;
        this.chance = chance;
        this.mean = mean;
        this.min = min;
        this.max = max;
    }

    @Override
    public String toString() {
        return item + " chance=" + chance + " mean=" + mean + " " + min + ".." + max;
    }
}
