package sh.pcx.xhomes.common.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * The cached rows of every player, as {@link DataService} keeps them: one list per player. The
 * list holds a single row for a feature with one row per player (the sample's join record) and
 * several for a feature such as named homes. Exists so the rules for replacing, dropping and
 * refreshing rows are written once and hold for both shapes:
 *
 * <ul>
 *   <li>A saved write answers with every row of its player as the database holds them
 *       afterwards, and that answer replaces the player's list ({@link #put}). An empty answer
 *       means the player has no rows left (a delete) and removes the player.</li>
 *   <li>A refresh replaces every list with the database's and drops the players the database
 *       no longer has, which is how a row deleted on another server leaves this cache
 *       ({@link #refresh}). Players whose writes are still queued keep their cached rows: the
 *       queued change is newer than what the database says.</li>
 * </ul>
 *
 * <h2>Threading</h2>
 * Reads ({@link #get}, {@link #first}, {@link #all}, {@link #size}) never block and may run on any
 * thread; every list handed out is immutable. Changes are made by {@link DataService} under its
 * lock, so that the cache and the write queue never disagree.
 *
 * @param <R> the row type, an immutable record
 */
public final class RowCache<R> {

    private final Function<R, UUID> owner;
    private final Map<UUID, List<R>> rows = new ConcurrentHashMap<>();

    /** @param owner the player a row belongs to */
    public RowCache(Function<R, UUID> owner) {
        this.owner = owner;
    }

    /** The cached rows of {@code player}; empty when there are none. Never blocks. */
    public List<R> get(UUID player) {
        List<R> cached = rows.get(player);
        return cached == null ? List.of() : cached;
    }

    /** The first cached row of {@code player}: the row, for a feature with one row per player. */
    public Optional<R> first(UUID player) {
        List<R> cached = get(player);
        return cached.isEmpty() ? Optional.empty() : Optional.of(cached.get(0));
    }

    /** Every cached row, in no particular order. A snapshot; never blocks. */
    public List<R> all() {
        List<R> out = new ArrayList<>();
        for (List<R> list : rows.values()) {
            out.addAll(list);
        }
        return out;
    }

    /** How many rows are cached, over all players. */
    public int size() {
        int count = 0;
        for (List<R> list : rows.values()) {
            count += list.size();
        }
        return count;
    }

    /** Replaces the rows of {@code player}; an empty list removes the player. Under the service's lock. */
    public void put(UUID player, List<R> list) {
        if (list.isEmpty()) {
            rows.remove(player);
        } else {
            rows.put(player, List.copyOf(list));
        }
    }

    /**
     * Replaces the rows of {@code player} with {@code change} applied to the cached ones (an empty
     * list when there are none). Under the service's lock.
     *
     * @return the rows afterwards
     */
    public List<R> update(UUID player, UnaryOperator<List<R>> change) {
        List<R> after = List.copyOf(change.apply(get(player)));
        put(player, after);
        return after;
    }

    /**
     * Makes the cache what the database holds: {@code stored} is every row the database returned.
     * Players in {@code keep} (writes still queued) are left as they are; every other player
     * gets exactly their stored rows, and a player with none is dropped. Under the service's lock.
     */
    public void refresh(List<R> stored, Set<UUID> keep) {
        Map<UUID, List<R>> grouped = new HashMap<>();
        for (R row : stored) {
            grouped.computeIfAbsent(owner.apply(row), player -> new ArrayList<>()).add(row);
        }
        // Deleted elsewhere: the database no longer lists the player.
        rows.keySet().removeIf(player -> !keep.contains(player) && !grouped.containsKey(player));
        for (Map.Entry<UUID, List<R>> entry : grouped.entrySet()) {
            if (!keep.contains(entry.getKey())) {
                put(entry.getKey(), entry.getValue());
            }
        }
    }
}
