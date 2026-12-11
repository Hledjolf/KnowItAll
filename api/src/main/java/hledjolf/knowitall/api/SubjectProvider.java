package hledjolf.knowitall.api;

import java.util.List;
import java.util.Map;

/**
 * A mod's content that appears while the server runs, in the mod's own namespace
 * {@code <owner>/...} and nothing else. KnowItAll asks for the subjects at registration; the provider pushes changes
 * with {@link KnowItAll#providerChanged}.
 */
public interface SubjectProvider {
    /** Every subject the provider owns now, as {@code <kind>:<owner>/<id>}. */
    List<String> subjects();

    /** A subject's current true facts (JSON-level values), or null when it no longer exists. */
    Map<String, Object> state(String subject);
}
