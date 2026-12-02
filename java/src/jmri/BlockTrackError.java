package jmri;

import java.util.Objects;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.beans.PropertyChangeSupport;

/**
 * Says whether a Block has a track error, such as a short circuit or a
 * derailment, from its <b>error sensor</b>: a sensor that is Active while
 * there is an error, from a short or derailment detector. It is the Block
 * equivalent of an OBlock's error sensor.
 * <p>
 * Nothing in JMRI acts on it by itself: it is for those that hold track or
 * follow trains.
 * <p>
 * A Block's error sensor is kept as its property {@link #ERROR_SENSOR_KEY},
 * so it is saved with the Block in the panel file. A change fires
 * {@link #PROPERTY_TRACK_ERROR} on the layout thread (Swing thread), with the
 * Block as its new value.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class BlockTrackError extends PropertyChangeSupport implements InstanceManagerAutoDefault, Disposable {

    /**
     * Property change fired when a Block's track error may have changed; the
     * new value is the Block.
     */
    public static final String PROPERTY_TRACK_ERROR = "blockTrackError";

    /** The Block property holding its error sensor's name. */
    public static final String ERROR_SENSOR_KEY = "ErrorSensor";

    private final BlockSensorWatcher sensors;

    public BlockTrackError() {
        sensors = new BlockSensorWatcher(ERROR_SENSOR_KEY, Set.of(),
                b -> firePropertyChange(PROPERTY_TRACK_ERROR, null, b));
    }

    /**
     * Whether a Block has a track error: its error sensor is Active.
     *
     * @param block the Block
     * @return true if it has one
     */
    public boolean isTrackError(@Nonnull Block block) {
        Sensor sensor = getErrorSensor(block);
        return sensor != null && sensor.getKnownState() == Sensor.ACTIVE;
    }

    /**
     * Why a Block has, or hasn't, a track error.
     *
     * @param block the Block
     * @return the reason, for the user; empty if it has no error sensor
     */
    @Nonnull
    public String getReason(@Nonnull Block block) {
        Sensor sensor = getErrorSensor(block);
        if (sensor == null) {
            return "";
        }
        return Bundle.getMessage("BlockTrackErrorFromSensor", sensor.getDisplayName(),
                sensor.describeState(sensor.getKnownState()));
    }

    /**
     * @param block the Block
     * @return its error sensor, or null if it has none or the sensor named
     *         doesn't exist
     */
    @CheckForNull
    public Sensor getErrorSensor(@Nonnull Block block) {
        return BlockSensorWatcher.sensorOf(block, ERROR_SENSOR_KEY);
    }

    /**
     * Set or clear a Block's error sensor.
     *
     * @param block      the Block
     * @param sensorName the sensor's name, or null or empty for none
     */
    public void setErrorSensor(@Nonnull Block block, @CheckForNull String sensorName) {
        BlockSensorWatcher.setSensorOf(Objects.requireNonNull(block, "block"), ERROR_SENSOR_KEY, sensorName);
        sensors.refresh(block);
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        sensors.dispose();
    }
}
