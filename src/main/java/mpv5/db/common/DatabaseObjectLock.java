/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.db.common;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mpv5.db.objects.User;
import mpv5.logging.Log;

/**
 * This class is used to lock objects to prevent parallel editing.
 * <br/>A lock is one row in the lock table ({@link Context#getLock()}), unique
 * by table and id of the record. A lock of this program instance is noted in
 * {@link #lockedObjects}, by table, id and user: several objects (e.g. the
 * same record in two tabs) share one lock row, which is deleted when the last
 * of them is released.
 */
public class DatabaseObjectLock {

    /**
     * The holder of a lock
     */
    public static final class Holder {

        /**
         * the user id
         */
        public final int userId;
        /**
         * the user name, may be null
         */
        public final String userName;

        Holder(int userId, String userName) {
            this.userId = userId;
            this.userName = userName;
        }

        /**
         * @return the name of the user, or its id if the name is not known
         */
        public String display() {
            return userName != null && !userName.trim().isEmpty() ? userName : ("#" + userId);
        }

        @Override
        public String toString() {
            return display();
        }
    }

    private volatile boolean LOCKED = false;
    private final DatabaseObject dbo;
    /**
     * the key of the lock while LOCKED (the record may get another id later,
     * e.g. when saved as a new record)
     */
    private String key;
    private Context lockedContext;
    private int lockedId;
    private User lockedBy;
    /**
     * The locks of this program instance: key (table@id#user) to the objects
     * sharing the lock row
     */
    public static final Map<String, Set<DatabaseObjectLock>> lockedObjects = new LinkedHashMap<String, Set<DatabaseObjectLock>>();

    /**
     * Creates a new lock for the given DatabaseObject.
     * <br/>This does not result in a locked object. Call {@link aquire()} to verify.
     * <br/>A Lock may fail if the DO is already locked, or not existing
     * @param dbo
     */
    public DatabaseObjectLock(DatabaseObject dbo) {
        this.dbo = dbo;
    }

    /**
     * @param context
     * @param id
     * @param user
     * @return the key of a lock: table identity, id and user
     */
    static String key(Context context, int id, User user) {
        return context.getDbIdentity() + "@" + id + "#" + (user == null ? 0 : user.__getIDS());
    }

    /**
     * @param user
     * @return false for no user or the default user (not logged in): no locks
     */
    static boolean canLock(User user) {
        return user != null && !user.isDefault() && user.__getIDS() != null && user.__getIDS() > 0;
    }

    /**
     * @return true if this object holds a lock
     */
    public boolean isLocked() {
        return LOCKED;
    }

    /**
     * @param context
     * @param id
     * @return true if this object holds the lock of this record
     */
    public boolean holds(Context context, int id) {
        return LOCKED && lockedContext != null && context != null && id == lockedId
                && lockedContext.getDbIdentity().equals(context.getDbIdentity());
    }

    /**
     * Checks if this lock is valid
     * @return TRUE if this Lock does represent a valid lock - if the DO is locked for the current user
     */
    public boolean aquire() {
        if (dbo.__getIDS().intValue() <= 0 || dbo.isReadOnly()) {
            return false;
        }
        User user = User.getCurrentUser();
        if (!canLock(user)) {
            Log.Debug(this, "No lock without a signed in user: " + dbo);
            return false;
        }
        String k = key(dbo.getContext(), dbo.__getIDS(), user);
        synchronized (lockedObjects) {
            if (LOCKED) {
                if (k.equals(key)) {
                    return true;
                }
                //the object is another record now (e.g. saved as new): release the old one
                release();
            }
            Set<DatabaseObjectLock> shared = lockedObjects.get(k);
            if (shared != null && !shared.isEmpty()) {
                //another object of the same record holds the lock of this user: share it
                Log.Debug(this, "Already locked for you: " + dbo);
                hold(k, user);
                shared.add(this);
                return true;
            }
        }
        return lock(k, user);
    }

    private void hold(String k, User user) {
        key = k;
        lockedContext = dbo.getContext();
        lockedId = dbo.__getIDS();
        lockedBy = user;
        LOCKED = true;
    }

    /**
     * Releases this lock, if valid. Does nothing if this lock is not valid at all.
     */
    public void release() {
        Context c;
        int id;
        User user;
        synchronized (lockedObjects) {
            if (!LOCKED) {
                return;
            }
            LOCKED = false;
            Set<DatabaseObjectLock> shared = lockedObjects.get(key);
            if (shared != null) {
                shared.remove(this);
                if (!shared.isEmpty()) {
                    Log.Debug(this, "Lock still used by another view: " + key);
                    return;
                }
                lockedObjects.remove(key);
            }
            c = lockedContext;
            id = lockedId;
            user = lockedBy;
        }
        Log.Debug(this, "Releasing item " + c.getDbIdentity() + "@" + id);
        QueryHandler.instanceOf().clone(Context.getLock()).removeLock(c, id, user);
    }

    private boolean lock(String k, User user) {
        try {
            Log.Debug(this, "Trying to lock item " + dbo);
            if (QueryHandler.instanceOf().clone(Context.getLock()).insertLock(dbo.getContext(), dbo.__getIDS(), user)) {
                synchronized (lockedObjects) {
                    hold(k, user);
                    lockedObjects.computeIfAbsent(k, x -> new LinkedHashSet<DatabaseObjectLock>()).add(this);
                }
                dbo.setLockHolder(null);
                return true;
            }
            //a database error (logged): not locked, but not read-only either
            return false;
        } catch (UnableToLockException ex) {
            Log.Debug(this, ex.getMessage());
            Holder h = holderOf(dbo.getContext(), dbo.__getIDS());
            dbo.setLockHolder(h != null ? h : new Holder(0, null));
            return false;
        }
    }

    /**
     * @param context
     * @param id
     * @return the holder of the lock of the record in the database, null if
     * not locked
     */
    public static Holder holderOf(Context context, int id) {
        if (context == null || id <= 0) {
            return null;
        }
        Object[] h = QueryHandler.instanceOf().clone(Context.getLock()).selectLockHolder(context, id);
        return h == null ? null : new Holder((Integer) h[0], (String) h[1]);
    }

    /**
     * @param dbo
     * @return the holder of the lock if another user than the current one
     * holds the lock of the record, otherwise null
     */
    public static Holder lockedByOther(DatabaseObject dbo) {
        if (dbo == null || !dbo.isExisting() || !Context.isLockable(dbo.getContext())) {
            return null;
        }
        Holder h = holderOf(dbo.getContext(), dbo.__getIDS());
        User me = User.getCurrentUser();
        if (h == null || (me != null && me.__getIDS() != null && h.userId == me.__getIDS())) {
            return null;
        }
        return h;
    }

    /**
     * @param user
     * @return the number of records this program instance holds locked for
     * the user
     */
    public static int countLockedFor(User user) {
        String suffix = "#" + (user == null ? 0 : user.__getIDS());
        int n = 0;
        synchronized (lockedObjects) {
            for (String k : lockedObjects.keySet()) {
                if (k.endsWith(suffix)) {
                    n++;
                }
            }
        }
        return n;
    }

    /**
     * Releases all the users objects, and all locked objects from this program instance
     * @param user
     */
    public static void releaseAllObjectsFor(User user) {
        if (user == null) {
            return;
        }
        String suffix = "#" + user.__getIDS();
        List<DatabaseObjectLock> held = new ArrayList<DatabaseObjectLock>();
        synchronized (lockedObjects) {
            for (java.util.Iterator<Map.Entry<String, Set<DatabaseObjectLock>>> it = lockedObjects.entrySet().iterator(); it.hasNext();) {
                Map.Entry<String, Set<DatabaseObjectLock>> e = it.next();
                if (e.getKey().endsWith(suffix)) {
                    held.addAll(e.getValue());
                    it.remove();
                }
            }
            for (DatabaseObjectLock l : held) {
                l.LOCKED = false;
            }
        }
        try {
            if (canLock(user)) {
                //all rows of the user at once (also those of a crashed session)
                QueryHandler.instanceOf().clone(Context.getLock()).removeLocksOf(user);
            }
        } catch (Exception ex) {
            Log.Debug(ex);
        }
    }

    /**
     * Forgets all locks of this program instance without touching the
     * database (e.g. after switching to another database)
     */
    public static void forgetAll() {
        synchronized (lockedObjects) {
            for (Set<DatabaseObjectLock> s : lockedObjects.values()) {
                for (DatabaseObjectLock l : s) {
                    l.LOCKED = false;
                }
            }
            lockedObjects.clear();
        }
    }
}
