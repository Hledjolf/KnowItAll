package hledjolf.knowitall.hytale;

import hledjolf.conditions.api.Registered;
import hledjolf.events.api.Emitted;
import hledjolf.events.api.EventTypeRegistration;
import hledjolf.events.api.Events;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import knowitall.engine.BusEvents;

/** KnowItAll's event types on CommandDeck's bus (CONTRACT.md §3.5), and the emits. */
final class EventsBridge {
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private EventsBridge() {
    }

    private static Events bus() {
        try {
            return Events.lookup();
        } catch (LinkageError e) {
            return null;
        }
    }

    /** Registers every type; returns how many were accepted. */
    static int register(KnowItAllPlugin plugin) {
        Events bus = bus();
        if (bus == null) {
            plugin.warn("CommandDeck's event bus isn't installed; knowitall.* events are off");
            return 0;
        }
        int ok = 0;
        for (BusEvents.Type t : BusEvents.TYPES) {
            Registered r = bus.registerEventType(new EventTypeRegistration(t.name, ConditionsBridge.OWNER, t.schema, t.description, BusEvents.SINCE));
            if (r.ok()) ok++;
            else plugin.warn("event type " + t.name + " refused: " + r.reason());
        }
        return ok;
    }

    /**
     * Whether anyone would receive an event of this type now (events API 1.1, CommandDeck 1.4.2): asked before every
     * event, and never kept, since a mod may subscribe at any time. True when the bus can't say.
     */
    static boolean heard(String type) {
        Events bus = bus();
        if (bus == null) return false;
        try {
            return bus.heard(type);
        } catch (LinkageError e) {
            return true; // a CommandDeck before 1.4.2
        }
    }

    static void emit(KnowItAllPlugin plugin, String world, String type, String payloadJson) {
        Events bus = bus();
        if (bus == null) return;
        Emitted e = bus.emit(type, payloadJson, world, null);
        if (!e.ok() && LOGGED.add(type + " " + e.code())) plugin.warn("event " + type + " wasn't emitted: " + e.code() + " " + e.pointer() + " " + e.message());
    }
}
