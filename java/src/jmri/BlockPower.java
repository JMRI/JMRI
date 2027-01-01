package jmri;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.beans.PropertyChangeSupport;
import jmri.util.ThreadingUtil;

/**
 * Answers one question: is this Block's track powered?
 * <p>
 * The answer is {@link State#POWERED}, {@link State#UNPOWERED} or
 * {@link State#UNKNOWN}, with its reason. Where it comes from, first that
 * answers:
 * <ol>
 * <li>The Block's own <b>power sensor</b>, if one is set: a sensor that is
 * Active while the Block's track has power, such as a power district's trip
 * output or a section switch on a DC cab-control layout. It can be inverted,
 * for a sensor that is Active while power is off. Any state but Active and
 * Inactive is UNKNOWN. Settling after power returns is the sensor's own Delay
 * to Active.</li>
 * <li>Otherwise the layout's power managers: UNPOWERED while any connection
 * reports power off or idle; POWERED once every connection that reports says
 * on, and {@link #SETTLING_MS} has passed since the last of them came on, so
 * that detection has settled; UNKNOWN otherwise, including while it
 * settles.</li>
 * </ol>
 * A connection can go on saying that power is off while trains run, as one
 * that was never told it came on does. So once a train is seen to go into
 * another Block, too long after for it to be running on, that is UNKNOWN too,
 * until a connection next reports a change (see {@link #trainEntered}).
 * <p>
 * Nothing in JMRI acts on the answer by itself: it is for those that hold
 * track or follow trains, which then treat an unpowered Block as unknown
 * rather than empty.
 * <p>
 * A Block's power sensor is kept as two of its properties,
 * {@link #POWER_SENSOR_KEY} and {@link #POWER_SENSOR_INVERTED_KEY}, so it is
 * saved with the Block in the panel file. A change of any Block's power fires
 * {@link #PROPERTY_POWER} on the layout thread (Swing thread), with the Block
 * as its new value, or null when the layout's power changed, which changes
 * every Block without a power sensor of its own.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
public class BlockPower extends PropertyChangeSupport implements InstanceManagerAutoDefault, Disposable {

    /** Whether a Block's track has power. */
    public enum State {
        /** Known to have power. */
        POWERED,
        /** Known to have no power. */
        UNPOWERED,
        /** Not known. */
        UNKNOWN
    }

    /**
     * Property change fired when a Block's power may have changed; the new
     * value is the Block, or null for every Block without a power sensor.
     */
    public static final String PROPERTY_POWER = "blockPower";

    /** The Block property holding its power sensor's name. */
    public static final String POWER_SENSOR_KEY = "PowerSensor";

    /**
     * The Block property, {@link Boolean#TRUE}, set when its power sensor is
     * Active while power is off.
     */
    public static final String POWER_SENSOR_INVERTED_KEY = "PowerSensorInverted";

    /** How long after the layout's power comes on before it counts as on. */
    public static final int SETTLING_MS = 1000;

    private final Set<PowerManager> powerManagers = ConcurrentHashMap.newKeySet();
    private final String powerManagerListName = InstanceManager.getListPropertyName(PowerManager.class);
    private final BlockSensorWatcher sensors;

    /** How many cuts are kept for the layout, and for each Block with a power sensor. */
    static final int CUTS_KEPT = 20;
    private final Object cutsLock = new Object();
    private final java.util.ArrayDeque<Cut> layoutCuts = new java.util.ArrayDeque<>();
    private final java.util.Map<Block, java.util.ArrayDeque<Cut>> blockCuts = new java.util.WeakHashMap<>();
    private volatile boolean settling = false;

    /** How long a train may run on after power goes off, by its own momentum or stored energy. */
    static final int RUN_ON_MS = 10000;
    private boolean beenOn = false;
    private long offNanos = 0;
    private boolean offDoubted = false; // a train has run since, so power can't be off

    private volatile State layoutPower = State.UNKNOWN;
    private volatile String layoutReason = "";
    /** Counts power changes, so a settling timer started before a newer change does nothing. */
    private int layoutChange = 0;
    private boolean disposed = false;

    private final PropertyChangeListener powerManagerListener = this::powerManagerChanged;
    private final PropertyChangeListener powerManagerListListener = this::powerManagerListChanged;

    public BlockPower() {
        InstanceManager.getList(PowerManager.class).forEach(this::listenTo);
        InstanceManager.addPropertyChangeListener(powerManagerListListener);
        sensors = new BlockSensorWatcher(POWER_SENSOR_KEY, Set.of(POWER_SENSOR_INVERTED_KEY),
                b -> {
                    if (b != null) {
                        noteCut(b);
                    }
                    firePropertyChange(PROPERTY_POWER, null, b);
                });
        workOutLayoutPower(false, System.nanoTime());
    }

    /**
     * Whether a Block's track has power.
     *
     * @param block the Block
     * @return POWERED, UNPOWERED or UNKNOWN
     */
    @Nonnull
    public State getPower(@Nonnull Block block) {
        Sensor sensor = getPowerSensor(block);
        if (sensor == null) {
            return layoutPower;
        }
        int known = sensor.getKnownState();
        boolean inverted = isPowerSensorInverted(block);
        if (known == Sensor.ACTIVE) {
            return inverted ? State.UNPOWERED : State.POWERED;
        } else if (known == Sensor.INACTIVE) {
            return inverted ? State.POWERED : State.UNPOWERED;
        }
        return State.UNKNOWN;
    }

    /**
     * A time a stretch of track was without power.
     *
     * @since 5.19.4
     */
    public static final class Cut {
        private final long fromNanos;
        private final long toNanos;

        Cut(long fromNanos, long toNanos) {
            this.fromNanos = fromNanos;
            this.toNanos = toNanos;
        }

        /**
         * @return when power was known to go off, on the
         *         {@link System#nanoTime()} scale
         */
        public long getFromNanos() {
            return fromNanos;
        }

        /**
         * @return when it was no longer known to be off, on the same scale;
         *         {@link Long#MAX_VALUE} while it still is
         */
        public long getToNanos() {
            return toNanos;
        }
    }

    /**
     * The last times a Block's track was known to be without power, since
     * this was first asked for.
     *
     * @param block the Block
     * @return the times, oldest first, the last perhaps not over; a copy
     * @since 5.19.4
     */
    @Nonnull
    public java.util.List<Cut> getCuts(@Nonnull Block block) {
        boolean own = getPowerSensor(block) != null;
        if (own) {
            noteCut(block);
        }
        synchronized (cutsLock) {
            java.util.ArrayDeque<Cut> cuts = own ? blockCuts.get(block) : layoutCuts;
            return cuts == null ? java.util.List.of() : new java.util.ArrayList<>(cuts);
        }
    }

    /**
     * Whether a Block's track is known to be without power, or has only just
     * been given it back, so that detection is still settling: what its
     * detector shows then says nothing about whether a train has left it.
     *
     * @param block the Block
     * @return true if it is; false also if its power isn't known
     * @since 5.19.4
     */
    public boolean isPowerOffOrSettling(@Nonnull Block block) {
        if (getPower(block) == State.UNPOWERED) {
            return true;
        }
        if (getPowerSensor(block) == null) {
            return settling;
        }
        java.util.List<Cut> cuts = getCuts(block);
        return !cuts.isEmpty()
                && System.nanoTime() - cuts.get(cuts.size() - 1).getToNanos() < SETTLING_MS * 1_000_000L;
    }

    /**
     * A train has been seen to go into a Block. If the layout's power is
     * reported off, and either it went off longer ago than a train may run on,
     * or it has been off for as long as JMRI has known, then it can't be off,
     * whatever is reported: it is taken as not known until a change is next
     * reported. A Block's own power sensor is always believed.
     *
     * @param block the Block
     * @param nanos when, on the {@link System#nanoTime()} scale
     * @since 5.19.4
     */
    @InvokeOnLayoutThread
    public void trainEntered(@Nonnull Block block, long nanos) {
        if (layoutPower == State.UNPOWERED && getPowerSensor(block) == null
                && (!beenOn || nanos - offNanos > RUN_ON_MS * 1_000_000L)) {
            offDoubted = true;
            workOutLayoutPower(true, nanos);
        }
    }

    private void noteCut(Block block) {
        synchronized (cutsLock) {
            // read in here, so that of two threads the last to write has the latest
            boolean off = getPower(block) == State.UNPOWERED;
            note(blockCuts.computeIfAbsent(block, b -> new java.util.ArrayDeque<>()), off, System.nanoTime());
        }
    }

    private static void note(java.util.ArrayDeque<Cut> cuts, boolean off, long nanos) {
        Cut last = cuts.peekLast();
        if (last != null && last.getToNanos() == Long.MAX_VALUE) {
            if (!off) {
                cuts.removeLast();
                cuts.addLast(new Cut(last.getFromNanos(), nanos));
            }
        } else if (off) {
            cuts.addLast(new Cut(nanos, Long.MAX_VALUE));
            if (cuts.size() > CUTS_KEPT) {
                cuts.removeFirst();
            }
        }
    }

    /**
     * The power managers that say whether trains have power. Where a layout
     * has several connections, that is the one whose throttles run the trains,
     * JMRI's default for throttles, if it can be told; otherwise all of them.
     */
    private Set<PowerManager> trainPowerManagers() {
        if (powerManagers.size() > 1) {
            jmri.ThrottleManager throttles = InstanceManager.getNullableDefault(jmri.ThrottleManager.class);
            for (SystemConnectionMemo memo : InstanceManager.getList(SystemConnectionMemo.class)) {
                if (throttles != null && memo.provides(jmri.ThrottleManager.class)
                        && memo.get(jmri.ThrottleManager.class) == throttles && memo.provides(PowerManager.class)) {
                    PowerManager pm = memo.get(PowerManager.class);
                    if (pm != null && powerManagers.contains(pm)) {
                        return Set.of(pm);
                    }
                }
            }
        }
        return powerManagers;
    }

    /**
     * Why a Block's power is what {@link #getPower(Block)} says.
     *
     * @param block the Block
     * @return the reason, for the user
     */
    @Nonnull
    public String getReason(@Nonnull Block block) {
        Sensor sensor = getPowerSensor(block);
        if (sensor == null) {
            return layoutReason;
        }
        return Bundle.getMessage("BlockPowerFromSensor", sensor.getDisplayName(),
                sensor.describeState(sensor.getKnownState()),
                Bundle.getMessage(isPowerSensorInverted(block) ? "BlockPowerSensorInverted" : "BlockPowerSensorDirect"));
    }

    /**
     * The layout's power, which every Block without a power sensor has.
     *
     * @return POWERED, UNPOWERED or UNKNOWN
     */
    @Nonnull
    public State getLayoutPower() {
        return layoutPower;
    }

    /**
     * @param block the Block
     * @return its power sensor, or null if it has none or the sensor named
     *         doesn't exist
     */
    @CheckForNull
    public Sensor getPowerSensor(@Nonnull Block block) {
        return BlockSensorWatcher.sensorOf(block, POWER_SENSOR_KEY);
    }

    /**
     * @param block the Block
     * @return true if its power sensor is Active while power is off
     */
    public boolean isPowerSensorInverted(@Nonnull Block block) {
        return Boolean.TRUE.equals(block.getProperty(POWER_SENSOR_INVERTED_KEY));
    }

    /**
     * Set or clear a Block's power sensor.
     *
     * @param block      the Block
     * @param sensorName the sensor's name, or null or empty for none
     * @param inverted   true if the sensor is Active while power is off
     */
    public void setPowerSensor(@Nonnull Block block, @CheckForNull String sensorName, boolean inverted) {
        Objects.requireNonNull(block, "block");
        BlockSensorWatcher.setSensorOf(block, POWER_SENSOR_KEY, sensorName);
        if (inverted && sensorName != null && !sensorName.isEmpty()) {
            block.setProperty(POWER_SENSOR_INVERTED_KEY, Boolean.TRUE);
        } else {
            block.removeProperty(POWER_SENSOR_INVERTED_KEY);
        }
        sensors.refresh(block);
    }

    private void listenTo(PowerManager pm) {
        if (powerManagers.add(pm)) {
            pm.addPropertyChangeListener(powerManagerListener);
        }
    }

    private void powerManagerChanged(PropertyChangeEvent e) {
        if (PowerManager.POWER.equals(e.getPropertyName())) {
            long nanos = System.nanoTime();
            ThreadingUtil.runOnLayoutEventually(() -> {
                offDoubted = false;
                workOutLayoutPower(true, nanos);
            });
        }
    }

    private void powerManagerListChanged(PropertyChangeEvent e) {
        if (!powerManagerListName.equals(e.getPropertyName())) {
            return;
        }
        if (e.getOldValue() instanceof PowerManager) {
            PowerManager pm = (PowerManager) e.getOldValue();
            if (powerManagers.remove(pm)) {
                pm.removePropertyChangeListener(powerManagerListener);
            }
        }
        if (e.getNewValue() instanceof PowerManager) {
            listenTo((PowerManager) e.getNewValue());
        }
        ThreadingUtil.runOnLayoutEventually(() -> workOutLayoutPower(true, System.nanoTime()));
    }

    /**
     * Work out the layout's power from its power managers, settling before
     * on counts.
     *
     * @param fire  true to fire a change if the answer changed
     * @param nanos when it may have changed, on the
     *              {@link System#nanoTime()} scale
     */
    private void workOutLayoutPower(boolean fire, long nanos) {
        if (disposed) {
            return;
        }
        int on = 0;
        String off = null;
        Set<PowerManager> managers = trainPowerManagers();
        for (PowerManager pm : managers) {
            int p = pm.getPower();
            if (p == PowerManager.OFF || p == PowerManager.IDLE) {
                off = pm.getUserName();
            } else if (p == PowerManager.ON) {
                on++;
            }
        }
        beenOn |= on > 0;
        String doubted = null;
        if (off != null) {
            if (offDoubted) {
                doubted = off;
                off = null;
            } else if (layoutPower != State.UNPOWERED) {
                offNanos = nanos;
            }
        }
        layoutChange++;
        settling = off == null && on > 0 && on == managers.size();
        synchronized (cutsLock) {
            note(layoutCuts, off != null, nanos);
        }
        if (off != null) {
            setLayoutPower(State.UNPOWERED, Bundle.getMessage("BlockPowerLayoutOff", off), fire);
        } else if (doubted != null) {
            setLayoutPower(State.UNKNOWN, Bundle.getMessage("BlockPowerLayoutDoubted", doubted), fire);
        } else if (settling) {
            setLayoutPower(State.UNKNOWN, Bundle.getMessage("BlockPowerLayoutSettling"), fire);
            int change = layoutChange;
            ThreadingUtil.runOnLayoutDelayed(() -> {
                if (!disposed && change == layoutChange) {
                    settling = false;
                    setLayoutPower(State.POWERED, Bundle.getMessage("BlockPowerLayoutOn"), true);
                }
            }, SETTLING_MS);
        } else {
            setLayoutPower(State.UNKNOWN, Bundle.getMessage("BlockPowerLayoutUnknown"), fire);
        }
    }

    private void setLayoutPower(State state, String reason, boolean fire) {
        State old = layoutPower;
        layoutPower = state;
        layoutReason = reason;
        if (fire && old != state) {
            firePropertyChange(PROPERTY_POWER, null, null);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        disposed = true;
        powerManagers.forEach(pm -> pm.removePropertyChangeListener(powerManagerListener));
        powerManagers.clear();
        InstanceManager.removePropertyChangeListener(powerManagerListListener);
        sensors.dispose();
    }
}
