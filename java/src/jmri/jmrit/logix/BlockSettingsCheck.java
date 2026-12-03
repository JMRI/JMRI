package jmri.jmrit.logix;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockManager;
import jmri.InstanceManager;
import jmri.Sensor;
import jmri.implementation.SignalSpeedMap;
import jmri.jmrit.trainrecord.SetUpCheck;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Finding;
import jmri.jmrit.trainrecord.TrainTrackingChecks.Kind;

import org.openide.util.lookup.ServiceProvider;

/**
 * Set-up checks of Blocks and OBlocks whose settings disagree, listed with
 * train tracking's own:
 * <ul>
 * <li>a Block and an OBlock with the same user name but different occupancy
 * sensors, which look like the same track but aren't;</li>
 * <li>a Block and an OBlock with the same occupancy sensor, so the same
 * track, but lengths more than {@value #LENGTH_TOLERANCE_PERCENT}% apart, so
 * Dispatcher and Warrants work out stopping and speeds over it
 * differently;</li>
 * <li>a speed on a Block or OBlock that is neither a number nor a name in
 * the signal speed table, so it is ignored where it is used. (A turnout's
 * speeds are checked when they are set.)</li>
 * </ul>
 * They only read; each finding says what is wrong, for the user to decide.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = SetUpCheck.class)
public class BlockSettingsCheck implements SetUpCheck {

    /** How far apart, in percent of the longer, two lengths may be. */
    static final int LENGTH_TOLERANCE_PERCENT = 5;

    /** {@inheritDoc} */
    @Override
    @Nonnull
    public List<Finding> check() {
        List<Finding> found = new ArrayList<>();
        List<OBlock> oblocks = new ArrayList<>(InstanceManager.getDefault(OBlockManager.class).getNamedBeanSet());
        List<Block> blocks = new ArrayList<>();
        for (Block b : InstanceManager.getDefault(BlockManager.class).getNamedBeanSet()) {
            if (!(b instanceof OBlock)) {
                blocks.add(b);
            }
        }
        for (Block b : blocks) {
            for (OBlock ob : oblocks) {
                compare(b, ob, found);
            }
        }
        for (Block b : blocks) {
            checkSpeed(b, found);
        }
        for (OBlock ob : oblocks) {
            checkSpeed(ob, found);
        }
        return found;
    }

    private static void compare(Block b, OBlock ob, List<Finding> found) {
        Sensor sb = b.getSensor();
        Sensor so = ob.getSensor();
        String name = b.getUserName();
        if (name != null && !name.isEmpty() && name.equals(ob.getUserName())
                && sb != null && so != null && sb != so) {
            found.add(new Finding(Kind.SETTINGS_DISAGREE, b, List.of(ob),
                    Bundle.getMessage("CheckSameNameOtherSensor", name, sb.getDisplayName(), so.getDisplayName())));
        }
        if (sb != null && sb == so) {
            float lb = b.getLengthMm();
            float lo = ob.getLengthMm();
            if (lb > 0 && lo > 0 && Math.abs(lb - lo) * 100 > LENGTH_TOLERANCE_PERCENT * Math.max(lb, lo)) {
                found.add(new Finding(Kind.SETTINGS_DISAGREE, b, List.of(ob),
                        Bundle.getMessage("CheckSameTrackLengths", b.getDisplayName(), ob.getDisplayName(),
                                sb.getDisplayName(), Long.toString(Math.round(lb)), Long.toString(Math.round(lo)))));
            }
        }
    }

    private static void checkSpeed(Block b, List<Finding> found) {
        String speed = b.getBlockSpeed();
        if (speed == null || speed.isEmpty()) {
            return;
        }
        String name = speed.contains("Global")
                ? InstanceManager.getDefault(BlockManager.class).getDefaultSpeed()
                : speed;
        if (!known(name)) {
            found.add(new Finding(Kind.SETTINGS_DISAGREE, b, List.of(),
                    Bundle.getMessage("CheckBlockSpeedUnknown", b.getDisplayName(), speed)));
        }
    }

    /**
     * A speed is known when it is a number or a name in the signal speed
     * table. Checked here without asking the table for its speed, which logs
     * a warning for an unknown name.
     */
    private static boolean known(String name) {
        try {
            Float.parseFloat(name);
            return true;
        } catch (NumberFormatException e) {
            return InstanceManager.getDefault(SignalSpeedMap.class).getValidSpeedNames().contains(name);
        }
    }
}
