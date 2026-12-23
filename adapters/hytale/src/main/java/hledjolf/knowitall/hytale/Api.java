package hledjolf.knowitall.hytale;

import hledjolf.knowitall.api.Answer;
import hledjolf.knowitall.api.BeliefView;
import hledjolf.knowitall.api.CollectionView;
import hledjolf.knowitall.api.EntryView;
import hledjolf.knowitall.api.Filter;
import hledjolf.knowitall.api.KnowItAll;
import hledjolf.knowitall.api.KnownSource;
import hledjolf.knowitall.api.Listener;
import hledjolf.knowitall.api.Position;
import hledjolf.knowitall.api.Result;
import hledjolf.knowitall.api.Source;
import hledjolf.knowitall.api.SubjectProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import knowitall.id.SubjectRef;

/**
 * The published API (CONTRACT.md §2–§4). Each call works on the store of the world whose thread it's on; from any
 * other thread a write is refused ({@code wrong_thread}) and a query answers as if nothing were known. Providers and
 * listeners are registered with every world's engine, including worlds opened later.
 */
final class Api implements KnowItAll {
    private final KnowItAllPlugin plugin;

    Api(KnowItAllPlugin plugin) {
        this.plugin = plugin;
    }

    private static final Result WRONG_THREAD = Result.refused("wrong_thread", "call KnowItAll on a world's thread");

    @Override
    public String apiVersion() {
        return VERSION;
    }

    @Override
    public Result hear(String player, String subject, Source source) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.hear(player, subject, source);
        }
    }

    @Override
    public hledjolf.knowitall.api.RecitalHandle recite(String speaker, String subject, double radius) {
        WorldKnowledge w = plugin.current(speaker);
        if (w == null) return hledjolf.knowitall.api.RecitalHandle.refused(WRONG_THREAD);
        java.util.UUID id;
        try {
            id = java.util.UUID.fromString(speaker);
        } catch (RuntimeException e) {
            return hledjolf.knowitall.api.RecitalHandle.refused(Result.refused("invalid", "speaker isn't an entity id: " + speaker));
        }
        knowitall.id.SubjectRef ref = knowitall.id.SubjectRef.parse(subject);
        if (ref == null) return hledjolf.knowitall.api.RecitalHandle.refused(Result.refused("invalid", "not a subject reference: " + subject));
        return plugin.singing.start(KnowItAllPlugin.here(), w, id, ref, radius);
    }

    @Override
    public Answer knows(String player, String subject, String fact, double minConfidence) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return Answer.UNKNOWN;
        synchronized (plugin.core) {
            return w.knowledge.knows(player, subject, fact, minConfidence);
        }
    }

    @Override
    public BeliefView belief(String player, String subject, String fact) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return null;
        synchronized (plugin.core) {
            return w.knowledge.belief(player, subject, fact);
        }
    }

    @Override
    public EntryView entry(String player, String subject) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return null;
        synchronized (plugin.core) {
            return w.knowledge.entry(player, subject);
        }
    }

    @Override
    public List<EntryView> find(String player, Filter filter) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return new ArrayList<>();
        synchronized (plugin.core) {
            return w.knowledge.find(player, filter);
        }
    }

    @Override
    public List<EntryView> nearby(String player, Position at, double radius, String kind, String thresholdFact, double atLeast) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return new ArrayList<>();
        synchronized (plugin.core) {
            return w.knowledge.nearby(player, at, radius, kind, thresholdFact, atLeast);
        }
    }

    @Override
    public List<KnownSource> knownSources(String player, String itemOrBlock) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return new ArrayList<>();
        synchronized (plugin.core) {
            return w.knowledge.knownSources(player, itemOrBlock);
        }
    }

    @Override
    public List<KnownSource> knownYields(String player, String subject) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return new ArrayList<>();
        synchronized (plugin.core) {
            return w.knowledge.knownYields(player, subject);
        }
    }

    @Override
    public CollectionView collection(String player, String set) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return null;
        synchronized (plugin.core) {
            return w.knowledge.collection(player, set);
        }
    }

    @Override
    public Result learn(String player, String subject, String fact, Object value, Source source) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.learn(player, subject, fact, value, source);
        }
    }

    @Override
    public Result learn(String player, String subject, Map<String, Object> facts, Source source, Map<String, Object> options) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.learn(player, subject, facts, source, options);
        }
    }

    @Override
    public Result learnBundle(String player, List<Map<String, Object>> teachings, Source source) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.learnBundle(player, teachings, source);
        }
    }

    @Override
    public Result reportYield(String player, String subject, String action, String methodKey, Map<String, Long> items, Source source) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.reportYield(player, subject, action, methodKey, items, source);
        }
    }

    @Override
    public Result giveBook(String player, String book) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        return Books.give(plugin, KnowItAllPlugin.here(), w, player, SubjectRef.parse(book));
    }

    @Override
    public Result createUnknown(String player, String subject, String hintKey, Source source) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.createUnknown(player, subject, hintKey, source);
        }
    }

    @Override
    public Result identify(String player, String subject, Source source) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.identify(player, subject, source);
        }
    }

    @Override
    public Result promote(String player, String subject, String owner) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.promote(player, subject, owner);
        }
    }

    @Override
    public Result tag(String player, String subject, String tag, String owner) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.tag(player, subject, tag, owner);
        }
    }

    @Override
    public Result untag(String player, String subject, String tag, String owner) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            return w.knowledge.untag(player, subject, tag, owner);
        }
    }

    @Override
    public List<Map<String, Object>> names(String subject) {
        WorldKnowledge w = plugin.current();
        if (w == null) return new ArrayList<>();
        synchronized (plugin.core) {
            return w.knowledge.names(subject);
        }
    }

    @Override
    public String knownName(String player, String subject) {
        WorldKnowledge w = plugin.current(player);
        if (w == null) return null;
        synchronized (plugin.core) {
            if (w.knowledge.knownName(player, subject) == null) return null; // also makes a place of Proscenium's a subject
            return w.notes.knownName(player, SubjectRef.parse(subject), FieldNotesCommand.NAMES); // a keyed name in words
        }
    }

    @Override
    public Result registerSubjectProvider(String owner, SubjectProvider provider) {
        return plugin.registerEverywhere(owner, k -> k.registerSubjectProvider(owner, provider), r -> r.registerProvider(owner, provider));
    }

    @Override
    public Result providerChanged(String owner, String subject, Map<String, Object> facts) {
        WorldKnowledge w = plugin.current();
        if (w == null) return WRONG_THREAD;
        synchronized (plugin.core) {
            Result last = Result.OK;
            for (WorldKnowledge x : plugin.worlds()) {
                Result r = x.knowledge.providerChanged(owner, subject, facts);
                if (!r.ok()) last = r;
            }
            return last;
        }
    }

    @Override
    public Result registerListener(String owner, Listener listener) {
        return plugin.registerEverywhere(owner, k -> k.registerListener(owner, listener), r -> r.registerListener(owner, listener));
    }

    @Override
    public int removeAll(String owner) {
        return plugin.removeEverywhere(owner);
    }
}
