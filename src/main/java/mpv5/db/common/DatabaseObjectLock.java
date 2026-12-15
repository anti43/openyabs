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
 * <br/>A lock belongs to one running program ({@link #instanceId()}), not to
 * a user: the same user in a second YaBS sees the record read-only. Each
 * program refreshes the heartbeat of its locks every minute (database time);
 * a lock without heartbeat for {@link #STALE_MS} belongs to a program that does
 * not run any more and is taken over.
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
        /**
         * the program instance holding the lock, may be null (old versions)
         */
        public final String instance;

        Holder(int userId, String userName) {
            this(userId, userName, null);
        }

        Holder(int userId, String userName, String instance) {
            this.userId = userId;
            this.userName = userName;
            this.instance = instance;
        }

        /**
         * @return true if the current user holds the lock (in another program)
         */
        public boolean isCurrentUser() {
            User me = User.getCurrentUser();
            return me != null && me.__getIDS() != null && me.__getIDS() == userId;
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

    /**
     * a lock without heartbeat for this time (ms) is abandoned
     */
    public static final long STALE_MS = 5 * 60 * 1000L;
    private static final long BEAT_MS = 60 * 1000L;
    private static volatile String instance = java.util.UUID.randomUUID().toString();
    /**
     * database time minus local time (ms)
     */
    private static volatile long clockOffset = 0;
    private static volatile boolean clockKnown = false;
    private static java.util.Timer heartbeat;

    /**
     * @return the id of this running program
     */
    public static String instanceId() {
        return instance;
    }

    /**
     * Another id for this program; for tests which act as several programs
     *
     * @param id
     */
    public static void useInstanceId(String id) {
        instance = id;
    }

    /**
     * @return the current time of the database (ms), from the local clock and
     * the offset read from the database
     */
    static long now() {
        if (!clockKnown) {
            syncClock();
        }
        return System.currentTimeMillis() + clockOffset;
    }

    private static void syncClock() {
        try {
            long before = System.currentTimeMillis();
            Long db = QueryHandler.instanceOf().clone(Context.getLock()).databaseTime();
            if (db != null) {
                clockOffset = db - (before + System.currentTimeMillis()) / 2;
            }
        } catch (Exception ex) {
            Log.Debug(DatabaseObjectLock.class, ex.getMessage());
        }
        clockKnown = true;
    }

    /**
     * Starts the heartbeat of the locks of this program (once)
     */
    private static synchronized void startHeartbeat() {
        if (heartbeat != null) {
            return;
        }
        heartbeat = new java.util.Timer("yabs-lock-heartbeat", true);
        heartbeat.schedule(new java.util.TimerTask() {
            @Override
            public void run() {
                boolean any;
                synchronized (lockedObjects) {
                    any = !lockedObjects.isEmpty();
                }
                if (!any) {
                    return;
                }
                try {
                    syncClock();
                    QueryHandler.instanceOf().clone(Context.getLock()).touchLocks(instance, now());
                } catch (Exception ex) {
                    Log.Debug(DatabaseObjectLock.class, ex.getMessage());
                }
            }
        }, BEAT_MS, BEAT_MS);
    }

    /**
     * @param holder
     * @return true if the lock belongs to a program which does not run any
     * more (no heartbeat for {@link #STALE_MS})
     */
    static boolean isStale(Object[] holder) {
        return holder != null && QueryHandler.isStale((String) holder[3], now() - STALE_MS);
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
     * the program instance the lock row was written with
     */
    private String lockedInstance;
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
        lockedInstance = instance;
        LOCKED = true;
    }

    /**
     * Releases this lock, if valid. Does nothing if this lock is not valid at all.
     */
    public void release() {
        Context c;
        int id;
        String inst;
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
            inst = lockedInstance;
        }
        Log.Debug(this, "Releasing item " + c.getDbIdentity() + "@" + id);
        QueryHandler.instanceOf().clone(Context.getLock()).removeLock(c, id, inst);
    }

    /**
     * Forgets the lock without touching the database: another program took it
     * over
     */
    void forget() {
        synchronized (lockedObjects) {
            if (!LOCKED) {
                return;
            }
            LOCKED = false;
            Set<DatabaseObjectLock> shared = lockedObjects.remove(key);
            if (shared != null) {
                for (DatabaseObjectLock l : shared) {
                    l.LOCKED = false;
                }
            }
        }
    }

    /**
     * Takes the lock over from whoever holds it (e.g. a program which hangs,
     * or a colleague who left the record open)
     *
     * @return true if this object holds the lock now
     */
    public boolean takeOver() {
        User user = User.getCurrentUser();
        if (dbo.__getIDS().intValue() <= 0 || !canLock(user)) {
            return false;
        }
        String k = key(dbo.getContext(), dbo.__getIDS(), user);
        if (QueryHandler.instanceOf().clone(Context.getLock()).takeOverLock(dbo.getContext(), dbo.__getIDS(), user, instance, now())) {
            synchronized (lockedObjects) {
                hold(k, user);
                lockedObjects.computeIfAbsent(k, x -> new LinkedHashSet<DatabaseObjectLock>()).add(this);
            }
            dbo.setLockHolder(null);
            startHeartbeat();
            return true;
        }
        return false;
    }

    private boolean lock(String k, User user) {
        try {
            Log.Debug(this, "Trying to lock item " + dbo);
            long t = now();
            if (QueryHandler.instanceOf().clone(Context.getLock()).insertLock(dbo.getContext(), dbo.__getIDS(), user, instance, t, t - STALE_MS)) {
                synchronized (lockedObjects) {
                    hold(k, user);
                    lockedObjects.computeIfAbsent(k, x -> new LinkedHashSet<DatabaseObjectLock>()).add(this);
                }
                dbo.setLockHolder(null);
                startHeartbeat();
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
        return h == null ? null : new Holder((Integer) h[0], (String) h[1], (String) h[2]);
    }

    /**
     * @param dbo
     * @return the holder of the lock if another program (also of the same
     * user) holds the lock of the record, otherwise null; abandoned locks
     * (see {@link #STALE_MS}) do not count
     */
    public static Holder lockedByOther(DatabaseObject dbo) {
        if (dbo == null || !dbo.isExisting() || !Context.isLockable(dbo.getContext())) {
            return null;
        }
        Object[] h = QueryHandler.instanceOf().clone(Context.getLock()).selectLockHolder(dbo.getContext(), dbo.__getIDS());
        if (h == null || instance.equals(h[2]) || isStale(h)) {
            return null;
        }
        return new Holder((Integer) h[0], (String) h[1], (String) h[2]);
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
     * Releases all the users objects of this program instance (and the
     * abandoned locks of programs which do not run any more)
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
                //all rows of the user in this program at once, and abandoned ones (crashed
                //programs); the locks of the same user in another running program stay
                QueryHandler.instanceOf().clone(Context.getLock()).removeLocksOf(user, instance, now() - STALE_MS);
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
        //another database may have another clock
        clockKnown = false;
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
