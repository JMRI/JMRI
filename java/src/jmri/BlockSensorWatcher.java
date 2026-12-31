package jmri;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.util.ThreadingUtil;

/**
 * Watches the sensor each Block names in one of its properties, such as its
 * power sensor, and says which Block to look at again when that sensor's state
 * changes, or when the property itself changes. Blocks made later, as when a
 * panel file loads, are watched as they are registered.
 * <p>
 * Changes are passed on, on the layout thread (Swing thread), to the
 * consumer given.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
final class BlockSensorWatcher implements Disposable {

    private final String key;
    private final Set<String> alsoKeys;
    private final Consumer<Block> changed;
    private final BlockManager blockManager;
    /** The sensor each Block with one is listened to through. */
    private final Map<Block, Sensor> watched = new HashMap<>();
    private boolean disposed = false;

    private final PropertyChangeListener blockListener = this::blockChanged;
    private final PropertyChangeListener blockManagerListener = this::blockManagerChanged;
    private final PropertyChangeListener sensorListener = this::sensorChanged;

    /**
     * @param key      the Block property naming the sensor, by its system
     *                 name
     * @param alsoKeys other Block properties whose change is passed on
     * @param changed  told which Block to look at again
     */
    BlockSensorWatcher(@Nonnull String key, @Nonnull Set<String> alsoKeys, @Nonnull Consumer<Block> changed) {
        this.key = key;
        this.alsoKeys = alsoKeys;
        this.changed = changed;
        blockManager = InstanceManager.getDefault(BlockManager.class);
        blockManager.addPropertyChangeListener(blockManagerListener);
        for (Block b : blockManager.getNamedBeanSet()) {
            b.addPropertyChangeListener(blockListener);
            watch(b);
        }
    }

    /**
     * @param block the Block
     * @param key   the property
     * @return the sensor its property names, or null if none, or if the
     *         sensor named doesn't exist
     */
    @CheckForNull
    static Sensor sensorOf(@Nonnull Block block, @Nonnull String key) {
        Object name = block.getProperty(key);
        if (!(name instanceof String) || ((String) name).isEmpty()) {
            return null;
        }
        return InstanceManager.getDefault(SensorManager.class).getSensor((String) name);
    }

    /**
     * Set or clear the sensor a Block's property names, keeping its system
     * name so that a renamed sensor is still found.
     *
     * @param block      the Block
     * @param key        the property
     * @param sensorName the sensor's user or system name; null or empty to
     *                   clear it
     */
    static void setSensorOf(@Nonnull Block block, @Nonnull String key, @CheckForNull String sensorName) {
        if (sensorName == null || sensorName.isEmpty()) {
            block.removeProperty(key);
            return;
        }
        Sensor sensor = InstanceManager.getDefault(SensorManager.class).getSensor(sensorName);
        block.setProperty(key, sensor == null ? sensorName : sensor.getSystemName());
    }

    /**
     * Look again at a Block whose property was set or removed here, since
     * removing a property fires no change.
     *
     * @param block the Block
     */
    void refresh(@Nonnull Block block) {
        ThreadingUtil.runOnLayoutEventually(() -> {
            if (!disposed) {
                watch(block);
                changed.accept(block);
            }
        });
    }

    private void blockManagerChanged(PropertyChangeEvent e) {
        if (!Manager.PROPERTY_BEANS.equals(e.getPropertyName())) {
            return;
        }
        ThreadingUtil.runOnLayoutEventually(() -> {
            if (disposed) {
                return;
            }
            if (e.getOldValue() instanceof Block) {
                Block b = (Block) e.getOldValue();
                b.removePropertyChangeListener(blockListener);
                unwatch(b);
            }
            if (e.getNewValue() instanceof Block) {
                Block b = (Block) e.getNewValue();
                b.removePropertyChangeListener(blockListener);
                b.addPropertyChangeListener(blockListener);
                watch(b);
            }
        });
    }

    private void blockChanged(PropertyChangeEvent e) {
        String name = e.getPropertyName();
        if (key.equals(name) || alsoKeys.contains(name)) {
            Block b = (Block) e.getSource();
            ThreadingUtil.runOnLayoutEventually(() -> {
                if (!disposed) {
                    watch(b);
                    changed.accept(b);
                }
            });
        }
    }

    private void sensorChanged(PropertyChangeEvent e) {
        if (!Sensor.PROPERTY_KNOWN_STATE.equals(e.getPropertyName())) {
            return;
        }
        ThreadingUtil.runOnLayoutEventually(() -> {
            if (disposed) {
                return;
            }
            for (Map.Entry<Block, Sensor> w : new HashMap<>(watched).entrySet()) {
                if (w.getValue() == e.getSource()) {
                    changed.accept(w.getKey());
                }
            }
        });
    }

    private void watch(Block b) {
        unwatch(b);
        Sensor s = sensorOf(b, key);
        if (s != null) {
            if (!watched.containsValue(s)) {
                s.addPropertyChangeListener(sensorListener);
            }
            watched.put(b, s);
        }
    }

    private void unwatch(Block b) {
        Sensor old = watched.remove(b);
        if (old != null && !watched.containsValue(old)) {
            old.removePropertyChangeListener(sensorListener);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void dispose() {
        disposed = true;
        blockManager.removePropertyChangeListener(blockManagerListener);
        for (Block b : blockManager.getNamedBeanSet()) {
            b.removePropertyChangeListener(blockListener);
        }
        for (Sensor s : new HashSet<>(watched.values())) {
            s.removePropertyChangeListener(sensorListener);
        }
        watched.clear();
    }
}
