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
                b -> firePropertyChange(PROPERTY_POWER, null, b));
        workOutLayoutPower(false);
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
            ThreadingUtil.runOnLayoutEventually(() -> workOutLayoutPower(true));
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
        ThreadingUtil.runOnLayoutEventually(() -> workOutLayoutPower(true));
    }

    /**
     * Work out the layout's power from its power managers, settling before
     * on counts.
     *
     * @param fire true to fire a change if the answer changed
     */
    private void workOutLayoutPower(boolean fire) {
        if (disposed) {
            return;
        }
        int on = 0;
        String off = null;
        for (PowerManager pm : powerManagers) {
            int p = pm.getPower();
            if (p == PowerManager.OFF || p == PowerManager.IDLE) {
                off = pm.getUserName();
            } else if (p == PowerManager.ON) {
                on++;
            }
        }
        layoutChange++;
        if (off != null) {
            setLayoutPower(State.UNPOWERED, Bundle.getMessage("BlockPowerLayoutOff", off), fire);
        } else if (on > 0 && on == powerManagers.size()) {
            setLayoutPower(State.UNKNOWN, Bundle.getMessage("BlockPowerLayoutSettling"), fire);
            int change = layoutChange;
            ThreadingUtil.runOnLayoutDelayed(() -> {
                if (!disposed && change == layoutChange) {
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
