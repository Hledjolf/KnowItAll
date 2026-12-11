package hledjolf.knowitall.hytale;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
import knowitall.catalogue.Catalogue;
import knowitall.json.Json;
import knowitall.json.Obj;
import knowitall.sidecar.Generated;
import knowitall.sidecar.Sidecars;

/**
 * The woods of each zone: one collection per zone of the species usual there, by their logs, and a hidden set of each
 * zone's regions, made by tools/census.py from Hal's Mapper's census of generated worlds. The file is beside this class,
 * outside {@code knowitall/}, so it isn't loaded as it stands: at boot it goes in as a sidecar file of ours, less any log
 * this game doesn't have. A server owner's override of {@link #FILE} is used instead, as it is.
 */
final class Woods {
    static final String RESOURCE = "woods.json";
    static final String FILE = "generated/woods.json";

    private Woods() {
    }

    /** Adds the woods to our own sidecars. Returns how many zones have them, or -1 for the server owner's own file. */
    static int add(List<Sidecars.ModFiles> all, Catalogue catalogue, Consumer<String> warn) {
        for (Sidecars.ModFiles m : all) {
            if (m.mod.equals(Singing.OWNER) && m.files.containsKey(FILE)) return -1;
        }
        String text;
        try (InputStream in = Woods.class.getResourceAsStream(RESOURCE)) {
            if (in == null) return 0;
            text = Generated.present(new String(in.readAllBytes(), StandardCharsets.UTF_8), catalogue::has);
        } catch (IOException | RuntimeException e) {
            warn.accept("the woods of each zone can't be read: " + e);
            return 0;
        }
        if (text == null) return 0;
        Families.put(all, FILE, text);
        int n = 0;
        for (Object o : Obj.list(Obj.map(Json.parse(text)), "sets")) {
            if (Obj.str(Obj.map(o), "members") == null && Obj.list(Obj.map(o), "members").size() > 0) n++;
        }
        return n;
    }
}
