package sh.pcx.xhomes.common.model;

import java.util.UUID;

/**
 * One named home of one player: a place they can teleport back to. Immutable; any thread.
 *
 * <p>The world is kept by name, which is what an admin sees in the server folder and what stays
 * the same when a world is copied to another machine. A home whose world is not loaded cannot be
 * used but is never deleted for it.
 *
 * @param owner     the player the home belongs to
 * @param name      the home's name in lower case (see {@link HomeNames}); unique per owner
 * @param world     the name of the world the home is in
 * @param createdAt epoch milliseconds (storage clock) of the write that created the home
 * @param updatedAt epoch milliseconds (storage clock) of the write that last set its place
 */
public record Home(UUID owner, String name, String world, double x, double y, double z, float yaw, float pitch,
                   long createdAt, long updatedAt) {

    /** A home set for the first time at {@code at}. */
    public static Home create(UUID owner, String name, String world, double x, double y, double z, float yaw,
                              float pitch, long at) {
        return new Home(owner, name, world, x, y, z, yaw, pitch, at, at);
    }

    /**
     * Whether the write stamped {@code at} created this home, rather than moved one that was
     * there. Decided by the creation time the database stored, like every question about history.
     */
    public boolean isCreatedBy(long at) {
        return createdAt == at;
    }

    /** This home with the place and time of {@code moved}, keeping when it was first created. */
    public Home movedTo(Home moved) {
        return new Home(owner, name, moved.world, moved.x, moved.y, moved.z, moved.yaw, moved.pitch, createdAt,
                moved.updatedAt);
    }
}
