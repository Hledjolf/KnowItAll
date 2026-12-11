package knowitall.catalogue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import knowitall.id.SubjectRef;
import knowitall.model.Change;
import knowitall.model.State;
import knowitall.model.Subject;
import knowitall.model.SubjectStatus;
import knowitall.model.Time;
import knowitall.odds.DropOdds;
import knowitall.odds.ItemOdds;
import knowitall.store.Store;

/**
 * The live catalogue (CATALOGUE-AND-VISIBILITY.md): what exists now, and the true odds of every route. At start-up
 * {@link #sync} compares it with the store's subjects: new things appear, changed facts add a State, things gone
 * from the game go dormant (never deleted), and dormant things that came back are present again.
 */
public final class Catalogue {
    /** What {@link #sync} changed, each list in ref order. */
    public static final class Diff {
        public final List<SubjectRef> appeared = new ArrayList<>();
        public final List<SubjectRef> changed = new ArrayList<>();
        public final List<SubjectRef> returned = new ArrayList<>();
        public final List<SubjectRef> dormant = new ArrayList<>();

        @Override
        public String toString() {
            return "appeared=" + appeared.size() + " changed=" + changed.size() + " returned=" + returned.size() + " dormant=" + dormant.size();
        }
    }

    private final Map<SubjectRef, CatalogueItem> items = new TreeMap<>();
    private final Map<String, List<Route>> routes = new TreeMap<>();
    private final DropOdds odds;
    private final Set<String> lists;
    private final Map<String, Map<String, ItemOdds>> listOdds = new TreeMap<>();
    public final String gameVersion;

    public Catalogue(CatalogueSource source) {
        for (CatalogueItem i : source.items()) items.put(i.ref, i);
        for (Route r : source.routes()) {
            String k = r.subject.text();
            List<Route> l = routes.get(k);
            if (l == null) {
                l = new ArrayList<>();
                routes.put(k, l);
            }
            l.add(r);
        }
        odds = new DropOdds(new TreeMap<>(source.dropLists()));
        lists = new TreeSet<>(source.dropLists().keySet());
        gameVersion = source.gameVersion();
    }

    public CatalogueItem item(SubjectRef ref) {
        return items.get(ref);
    }

    public boolean has(SubjectRef ref) {
        return items.containsKey(ref);
    }

    /** All catalogue items in ref order. */
    public List<CatalogueItem> items() {
        return new ArrayList<>(items.values());
    }

    /** The routes a subject yields by, in the order the source gave them. */
    public List<Route> routes(SubjectRef subject) {
        List<Route> l = routes.get(subject.text());
        return l == null ? Collections.<Route>emptyList() : Collections.unmodifiableList(l);
    }

    /**
     * Adds a route learned while the game runs (a creature's kill route, known only per spawned NPC). Returns false
     * when the subject already has a route with that action.
     */
    public boolean addRoute(Route r) {
        String k = r.subject.text();
        List<Route> l = routes.get(k);
        if (l == null) {
            l = new ArrayList<>();
            routes.put(k, l);
        }
        for (Route x : l) {
            if (x.action.equals(r.action)) return false;
        }
        l.add(r);
        added++;
        return true;
    }

    private int added;

    /** How many routes were learned while the game ran. */
    public int routesAdded() {
        return added;
    }

    /** True odds per item for one event of {@code route}. */
    public List<ItemOdds> trueOdds(Route route) {
        if (route.inline != null) return odds.event(route.inline, route.quantity, route.item);
        return odds.event(route.listId, route.quantity, route.item);
    }

    /** The route a subject yields by with one action, or null. */
    public Route route(SubjectRef subject, String action) {
        for (Route r : routes(subject)) {
            if (r.action.equals(action)) return r;
        }
        return null;
    }

    /** Base odds per item for one roll of a game drop list, or null when the catalogue has no such list. */
    public Map<String, ItemOdds> listOdds(String listId) {
        if (listId == null || !lists.contains(listId)) return null;
        Map<String, ItemOdds> m = listOdds.get(listId);
        if (m == null) {
            m = new TreeMap<>();
            for (ItemOdds o : odds.event(listId, 1, null)) m.put(o.item, o);
            listOdds.put(listId, m);
        }
        return Collections.unmodifiableMap(m);
    }

    /**
     * What one roll of an action gives, as a short hash of its true odds (decision 14): the same while the game's list
     * gives the same things at the same odds, whatever its id or the game's version. {@code list} is the list counted
     * when it isn't the route's own. Null when the catalogue doesn't know the odds.
     */
    public String signature(SubjectRef subject, String action, String list) {
        String key = list != null ? list : subject.text() + "|" + action;
        String had = signatures.get(key);
        if (had != null) return had;
        String now = workOutSignature(subject, action, list);
        if (now != null) signatures.put(key, now);
        return now;
    }

    /** By list, or by subject and action: the loaded assets don't change while the game runs, and every drop asks. */
    private final Map<String, String> signatures = new TreeMap<>();

    private String workOutSignature(SubjectRef subject, String action, String list) {
        Iterable<ItemOdds> all;
        if (list != null) {
            Map<String, ItemOdds> m = listOdds(list);
            if (m == null) return null;
            all = m.values();
        } else {
            Route r = route(subject, action);
            if (r == null) return null;
            all = trueOdds(r);
        }
        TreeMap<String, String> parts = new TreeMap<>();
        for (ItemOdds o : all) {
            if (o.chance > 0) parts.put(o.item, Math.round(o.chance * 1e6) + "," + Math.round(o.mean * 1e6) + "," + o.min + "," + o.max);
        }
        long h = 0xcbf29ce484222325L; // FNV-1a, 64 bits
        for (Map.Entry<String, String> p : parts.entrySet()) {
            String s = p.getKey() + "=" + p.getValue() + ";";
            for (int i = 0; i < s.length(); i++) h = (h ^ s.charAt(i)) * 0x100000001b3L;
        }
        String hex = Long.toHexString(h);
        StringBuilder b = new StringBuilder();
        for (int i = hex.length(); i < 16; i++) b.append('0');
        return b.append(hex).toString();
    }

    /** Missing and cyclic drop lists met while working out odds. */
    public List<String> oddsNotes() {
        return odds.notes();
    }

    /** Brings the store's catalogue-sourced subjects in line with the game as it is now. */
    public Diff sync(Store store, Time now) {
        Diff d = new Diff();
        for (CatalogueItem i : items.values()) {
            Subject s = store.subject(i.ref);
            if (s == null) {
                s = new Subject(i.ref, i.origin, SubjectStatus.PRESENT, new State(now, Change.APPEARED, i.facts, "catalogue"));
                s.names = i.names;
                store.saveSubject(s);
                d.appeared.add(i.ref);
                continue;
            }
            if (!fromCatalogue(s)) continue;
            boolean dirty = false;
            if (s.status() == SubjectStatus.DORMANT) {
                s.setStatus(SubjectStatus.PRESENT);
                s.add(new State(now, Change.APPEARED, s.keeping(i.facts, null), "catalogue"));
                d.returned.add(i.ref);
                dirty = true;
            } else if (!Subject.plain(lastFromCatalogue(s).facts).equals(i.facts)) {
                // Compared with what the catalogue said last, so an operator's true value (a later State, source
                // operator) stands until the game itself changes that thing.
                s.add(new State(now, Change.CHANGED, s.keeping(i.facts, null), "catalogue"));
                d.changed.add(i.ref);
                dirty = true;
            }
            if (i.names == null ? s.names != null : !i.names.equals(s.names)) {
                s.names = i.names;
                dirty = true;
            }
            if (dirty) store.saveSubject(s);
        }
        for (Subject s : new ArrayList<>(store.subjects())) {
            if (!fromCatalogue(s) || s.status() != SubjectStatus.PRESENT || items.containsKey(s.ref)) continue;
            s.setStatus(SubjectStatus.DORMANT);
            store.saveSubject(s);
            d.dormant.add(s.ref);
        }
        return d;
    }

    /** The newest State the catalogue wrote. */
    private static State lastFromCatalogue(Subject s) {
        for (int i = s.states().size() - 1; i >= 0; i--) {
            if ("catalogue".equals(s.states().get(i).source)) return s.states().get(i);
        }
        return s.states().get(0);
    }

    /** Subjects the catalogue owns: their first State came from it. Sidecar and provider subjects are theirs. */
    private static boolean fromCatalogue(Subject s) {
        return "catalogue".equals(s.states().get(0).source);
    }
}
