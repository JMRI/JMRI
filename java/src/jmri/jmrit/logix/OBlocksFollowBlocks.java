package jmri.jmrit.logix;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Manager;
import jmri.Sensor;

/**
 * Keeps an OBlock in step with the Block of the same user name, as Import
 * Blocks as Occupancy Blocks makes them: when the Block's occupancy sensor or
 * length is changed, the OBlock's is changed too, so that the two don't drift
 * apart.
 * <p>
 * Only an OBlock that still has the Block's old sensor, or old length,
 * follows: one the user set differently on purpose is left alone.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
final class OBlocksFollowBlocks implements PropertyChangeListener {

    private final OBlockManager oblocks;
    /** Each Block listened to, with its sensor and length as last seen. */
    private final Map<Block, Seen> watched = new HashMap<>();
    private BlockManager blocks;
    private final PropertyChangeListener beansChanged = e -> watch();

    OBlocksFollowBlocks(@Nonnull OBlockManager oblocks) {
        this.oblocks = oblocks;
    }

    /**
     * Start following, if there are Blocks. Called again as OBlocks are made,
     * as there may be none yet the first time; a Block manager is not made
     * just for this.
     */
    void start() {
        if (blocks != null || !InstanceManager.containsDefault(BlockManager.class)) {
            return;
        }
        blocks = InstanceManager.getDefault(BlockManager.class);
        blocks.addPropertyChangeListener(Manager.PROPERTY_BEANS, beansChanged);
        watch();
    }

    void stop() {
        if (blocks != null) {
            blocks.removePropertyChangeListener(Manager.PROPERTY_BEANS, beansChanged);
        }
        watched.keySet().forEach(b -> b.removePropertyChangeListener(this));
        watched.clear();
        blocks = null;
    }

    /** Listen to each Block the manager has, and no longer to those it has let go. */
    private void watch() {
        if (blocks == null) {
            return;
        }
        Set<Block> now = new HashSet<>(blocks.getNamedBeanSet());
        now.removeIf(b -> b instanceof OBlock);
        for (Block b : now) {
            if (!watched.containsKey(b)) {
                watched.put(b, new Seen(b));
                b.addPropertyChangeListener(this);
            }
        }
        watched.keySet().removeIf(b -> {
            if (now.contains(b)) {
                return false;
            }
            b.removePropertyChangeListener(this);
            return true;
        });
    }

    /**
     * Any change of a Block is a chance to see whether its sensor or length
     * has changed: Layout Editor sets a Block's sensor without saying so, and
     * the Block's occupancy then changes as soon as the new sensor reports.
     */
    @Override
    public void propertyChange(PropertyChangeEvent e) {
        if (!(e.getSource() instanceof Block)) {
            return;
        }
        Block b = (Block) e.getSource();
        Seen was = watched.get(b);
        if (was == null) {
            return;
        }
        Seen now = new Seen(b);
        watched.put(b, now);
        OBlock ob = follower(b);
        if (ob == null) {
            return;
        }
        if (now.sensor != was.sensor && ob.getSensor() == was.sensor) {
            ob.setSensor(now.sensor == null ? null : now.sensor.getSystemName());
            log.info("Occupancy Block {} follows Block {}: sensor {}", ob.getDisplayName(), b.getDisplayName(),
                    now.sensor == null ? "none" : now.sensor.getDisplayName());
        }
        if (Math.abs(now.length - was.length) >= 0.5f && Math.abs(ob.getLengthMm() - was.length) < 0.5f) {
            ob.setLength(now.length);
            log.info("Occupancy Block {} follows Block {}: length {} mm", ob.getDisplayName(), b.getDisplayName(),
                    now.length);
        }
    }

    /** A Block's sensor and length at one time. */
    private static final class Seen {
        final Sensor sensor;
        final float length;

        Seen(@Nonnull Block b) {
            sensor = b.getSensor();
            length = b.getLengthMm();
        }
    }

    /** The OBlock of the Block's track, by its user name, as the import names it. */
    @CheckForNull
    private OBlock follower(@Nonnull Block b) {
        String name = b.getUserName();
        if (name == null || name.isEmpty()) {
            return null;
        }
        return oblocks.getByUserName(name);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OBlocksFollowBlocks.class);
}
