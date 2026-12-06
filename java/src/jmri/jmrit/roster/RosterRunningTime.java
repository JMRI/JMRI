package jmri.jmrit.roster;

import java.beans.PropertyChangeListener;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.LocoAddress;
import jmri.LocoSpeedSource;
import jmri.ShutDownManager;
import jmri.ThrottleManager;
import jmri.util.ThreadingUtil;

/**
 * Records how long each loco in the roster runs, and says when one is due for
 * service, when Preferences &gt; Roster says to.
 * <p>
 * A loco is running from the first speed above 0 commanded for its address
 * until a speed of 0, an emergency stop, or the release of its address. The
 * speeds come from every {@link LocoSpeedSource}: every throttle JMRI holds,
 * and on connections that can see them, throttles JMRI doesn't hold. Time is
 * added to the one roster entry with that address; where no entry, or more
 * than one, has it, nothing is recorded.
 * <p>
 * Kept as roster entry attributes, so they show as Roster columns and are
 * saved with the roster:
 * <ul>
 * <li>{@value #RUNNING_SECONDS}: the time run, in seconds;</li>
 * <li>{@value #SERVICE_INTERVAL_HOURS}: how many hours a loco runs between
 * services, entered by the user;</li>
 * <li>{@value #SERVICED_AT_SECONDS}: the time run when it was last
 * serviced.</li>
 * </ul>
 * The roster is saved when a loco stops after {@value #SAVE_AFTER_SECONDS}
 * seconds of running not yet saved, and when JMRI shuts down.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class RosterRunningTime implements LocoSpeedSource.Listener, InstanceManagerAutoDefault {

    /** Roster entry attribute: seconds run. */
    public static final String RUNNING_SECONDS = "RunningSeconds"; // NOI18N
    /** Roster entry attribute: hours to run between services. */
    public static final String SERVICE_INTERVAL_HOURS = "ServiceIntervalHours"; // NOI18N
    /** Roster entry attribute: seconds run when last serviced. */
    public static final String SERVICED_AT_SECONDS = "ServicedAtSeconds"; // NOI18N
    /** Seconds of running not yet saved after which a stop saves the roster. */
    public static final long SAVE_AFTER_SECONDS = 600;

    private final Map<LocoAddress, Long> movingSince = new HashMap<>();
    private final Set<RosterEntry> unsaved = new HashSet<>();
    private final Set<RosterEntry> warned = new HashSet<>();
    private final Set<LocoSpeedSource> attached = Collections.newSetFromMap(new IdentityHashMap<>());
    private final PropertyChangeListener sourcesChanged = e -> ThreadingUtil.runOnLayoutEventually(this::attach);
    private final Runnable shutDownTask = this::save;
    private long unsavedSeconds = 0;
    private boolean started = false;

    /**
     * Start recording.
     */
    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        InstanceManager.addPropertyChangeListener(InstanceManager.getListPropertyName(ThrottleManager.class),
                sourcesChanged);
        InstanceManager.addPropertyChangeListener(InstanceManager.getListPropertyName(LocoSpeedSource.class),
                sourcesChanged);
        InstanceManager.getDefault(ShutDownManager.class).register(shutDownTask);
        attach();
    }

    /**
     * Stop recording, saving what has been recorded.
     */
    public synchronized void stop() {
        if (!started) {
            return;
        }
        started = false;
        InstanceManager.removePropertyChangeListener(InstanceManager.getListPropertyName(ThrottleManager.class),
                sourcesChanged);
        InstanceManager.removePropertyChangeListener(InstanceManager.getListPropertyName(LocoSpeedSource.class),
                sourcesChanged);
        InstanceManager.getDefault(ShutDownManager.class).deregister(shutDownTask);
        for (LocoSpeedSource s : attached) {
            s.removeLocoSpeedListener(this);
        }
        attached.clear();
        movingSince.clear();
        save();
    }

    public synchronized boolean isStarted() {
        return started;
    }

    private synchronized void attach() {
        if (!started) {
            return;
        }
        for (ThrottleManager tm : InstanceManager.getList(ThrottleManager.class)) {
            if (tm instanceof LocoSpeedSource && attached.add((LocoSpeedSource) tm)) {
                ((LocoSpeedSource) tm).addLocoSpeedListener(this);
            }
        }
        for (LocoSpeedSource s : InstanceManager.getList(LocoSpeedSource.class)) {
            if (attached.add(s)) {
                s.addLocoSpeedListener(this);
            }
        }
    }

    @Override
    public void speedCommanded(@Nonnull LocoAddress address, float speed, boolean forward, long timeNanos) {
        if (speed > 0.0f) {
            synchronized (this) {
                movingSince.putIfAbsent(address, timeNanos);
            }
        } else {
            stopped(address, timeNanos);
        }
    }

    @Override
    public void released(@Nonnull LocoAddress address, long timeNanos) {
        stopped(address, timeNanos);
    }

    private void stopped(LocoAddress address, long timeNanos) {
        Long since;
        synchronized (this) {
            since = movingSince.remove(address);
        }
        if (since == null) {
            return;
        }
        long seconds = Math.max(0, (timeNanos - since) / 1_000_000_000L);
        if (seconds > 0) {
            ThreadingUtil.runOnLayoutEventually(() -> addTime(address, seconds));
        }
    }

    /**
     * The one roster entry with an address.
     *
     * @param address the address
     * @return the entry, or null if no entry or more than one has it
     */
    @CheckForNull
    static RosterEntry entryFor(@Nonnull LocoAddress address) {
        RosterEntry found = null;
        for (RosterEntry re : Roster.getDefault().getEntriesByDccAddress(String.valueOf(address.getNumber()))) {
            DccLocoAddress a = re.getDccLocoAddress();
            if (address instanceof DccLocoAddress && a != null
                    && a.isLongAddress() != ((DccLocoAddress) address).isLongAddress()) {
                continue;
            }
            if (found != null) {
                return null; // more than one: can't tell which
            }
            found = re;
        }
        return found;
    }

    private synchronized void addTime(LocoAddress address, long seconds) {
        RosterEntry re = entryFor(address);
        if (re == null) {
            return;
        }
        setRunningSeconds(re, getRunningSeconds(re) + seconds);
        unsaved.add(re);
        unsavedSeconds += seconds;
        if (isDueForService(re) && warned.add(re)) {
            log.warn("{} is due for service: it has run {} hours since it was last serviced, and its interval is {} hours",
                    re.getId(), hours(getRunningSeconds(re) - getServicedAtSeconds(re)), getServiceIntervalHours(re));
        }
        if (unsavedSeconds >= SAVE_AFTER_SECONDS) {
            save();
        }
    }

    /**
     * Save the roster entries whose running time has changed, and the roster.
     */
    public synchronized void save() {
        if (unsaved.isEmpty()) {
            return;
        }
        for (RosterEntry re : unsaved) {
            re.updateFile();
        }
        Roster.getDefault().writeRoster();
        unsaved.clear();
        unsavedSeconds = 0;
    }

    /**
     * @param re a roster entry
     * @return the seconds it has run; 0 if none recorded
     */
    public static long getRunningSeconds(@Nonnull RosterEntry re) {
        return parse(re.getAttribute(RUNNING_SECONDS));
    }

    public static void setRunningSeconds(@Nonnull RosterEntry re, long seconds) {
        re.putAttribute(RUNNING_SECONDS, Long.toString(seconds));
    }

    /**
     * @param re a roster entry
     * @return the hours it should run between services; 0 if none set
     */
    public static long getServiceIntervalHours(@Nonnull RosterEntry re) {
        return parse(re.getAttribute(SERVICE_INTERVAL_HOURS));
    }

    /**
     * Set the hours a loco should run between services.
     *
     * @param re    the roster entry
     * @param hours the hours; 0 for none
     */
    public static void setServiceIntervalHours(@Nonnull RosterEntry re, long hours) {
        if (hours <= 0) {
            re.deleteAttribute(SERVICE_INTERVAL_HOURS);
        } else {
            re.putAttribute(SERVICE_INTERVAL_HOURS, Long.toString(hours));
        }
    }

    /**
     * @param re a roster entry
     * @return the seconds it had run when last serviced; 0 if never
     */
    public static long getServicedAtSeconds(@Nonnull RosterEntry re) {
        return parse(re.getAttribute(SERVICED_AT_SECONDS));
    }

    /**
     * Record that a loco has been serviced now.
     *
     * @param re the roster entry
     */
    public void serviced(@Nonnull RosterEntry re) {
        re.putAttribute(SERVICED_AT_SECONDS, Long.toString(getRunningSeconds(re)));
        synchronized (this) {
            warned.remove(re);
            unsaved.add(re);
        }
    }

    /**
     * @param re a roster entry
     * @return true if it has a service interval and has run at least that
     *         long since it was last serviced
     */
    public static boolean isDueForService(@Nonnull RosterEntry re) {
        long interval = getServiceIntervalHours(re);
        return interval > 0 && getRunningSeconds(re) - getServicedAtSeconds(re) >= interval * 3600;
    }

    /**
     * @param seconds a time in seconds
     * @return the time in hours, to one decimal place
     */
    @Nonnull
    public static String hours(long seconds) {
        return String.format("%.1f", seconds / 3600.0);
    }

    private static long parse(@CheckForNull String s) {
        if (s == null || s.isEmpty()) {
            return 0;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * @return the roster entries now in the roster, for the service window
     */
    @Nonnull
    static List<RosterEntry> entries() {
        return Roster.getDefault().getAllEntries();
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RosterRunningTime.class);

}
