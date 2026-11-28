package jmri.jmrit.beantable;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nonnull;

import jmri.Block;
import jmri.BlockManager;
import jmri.EntryPoint;
import jmri.InstanceManager;
import jmri.Path;
import jmri.Section;
import jmri.SectionManager;

/**
 * Makes a one-Block Section for each Block with an occupancy Sensor that is
 * not yet in any Section, as when setting up Dispatcher on a new panel, such as
 * one drawn from AnyRail. Each Section's entry points come from its Block's
 * Paths; their directions are set where the Block is entered from no more than
 * two compass directions, and otherwise left for the user, with a comment on
 * the Section saying so.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public final class SectionsFromBlocks {

    private SectionsFromBlocks() {
    }

    /** What would be done, or was done, for one Block. */
    public static final class Plan {

        final Block block;
        final List<EntryPoint> entryPoints;
        final boolean directionsSet;

        Plan(Block block, List<EntryPoint> entryPoints, boolean directionsSet) {
            this.block = block;
            this.entryPoints = entryPoints;
            this.directionsSet = directionsSet;
        }

        /** @return the Block */
        public Block getBlock() {
            return block;
        }

        /** @return true if the entry point directions could be set */
        public boolean isDirectionsSet() {
            return directionsSet;
        }

        /** @return the number of entry points */
        public int getEntryPointCount() {
            return entryPoints.size();
        }
    }

    /**
     * Work out the Sections to make: one for each Block that has an occupancy
     * Sensor and is not in any Section.
     *
     * @return one plan for each Block, in Block order
     */
    @Nonnull
    public static List<Plan> plan() {
        List<Block> inSections = new ArrayList<>();
        for (Section s : InstanceManager.getDefault(SectionManager.class).getNamedBeanSet()) {
            inSections.addAll(s.getBlockList());
        }
        List<Plan> plans = new ArrayList<>();
        for (Block b : InstanceManager.getDefault(BlockManager.class).getNamedBeanSet()) {
            if (b.getSensor() == null || inSections.contains(b)) {
                continue;
            }
            List<EntryPoint> eps = new ArrayList<>();
            for (Path p : b.getPaths()) {
                if (p.getBlock() != null && p.getBlock() != b) {
                    eps.add(new EntryPoint(b, p.getBlock(), Path.decodeDirection(p.getFromBlockDirection())));
                }
            }
            plans.add(new Plan(b, eps, setDirections(eps)));
        }
        return plans;
    }

    /**
     * Set the entry points' directions: forward for the first one's compass
     * direction, reverse for one other. More than two compass directions
     * cannot be set.
     *
     * @return true if set
     */
    private static boolean setDirections(List<EntryPoint> eps) {
        String forward = null;
        String reverse = null;
        for (EntryPoint ep : eps) {
            String dir = ep.getFromBlockDirection();
            if (forward == null || forward.equals(dir)) {
                forward = dir;
                ep.setTypeForward();
            } else if (reverse == null || reverse.equals(dir)) {
                reverse = dir;
                ep.setTypeReverse();
            } else {
                return false;
            }
        }
        return true;
    }

    /**
     * Make the Sections planned. Each is named after its Block, or after its
     * Block with " Section" added if a Section of that name already exists.
     *
     * @param plans the plans, as from {@link #plan()}
     * @return the Sections made
     */
    @Nonnull
    public static List<Section> create(@Nonnull List<Plan> plans) {
        SectionManager sm = InstanceManager.getDefault(SectionManager.class);
        List<Section> made = new ArrayList<>();
        for (Plan p : plans) {
            String name = p.block.getDisplayName();
            if (sm.getByUserName(name) != null) {
                name = Bundle.getMessage("SectionsFromBlocksName", name);
            }
            if (sm.getByUserName(name) != null) {
                continue;
            }
            Section s = sm.createNewSection(name);
            s.addBlock(p.block);
            if (p.directionsSet) {
                for (EntryPoint ep : p.entryPoints) {
                    if (ep.isForwardType()) {
                        s.addToForwardList(ep);
                    } else {
                        s.addToReverseList(ep);
                    }
                }
            } else {
                s.setComment(Bundle.getMessage("SectionsFromBlocksComment", p.entryPoints.size()));
            }
            made.add(s);
        }
        return made;
    }

    /**
     * Describe plans as text, one Block a line, as shown before they are made
     * and copied.
     *
     * @param plans the plans
     * @return the text
     */
    @Nonnull
    public static String text(@Nonnull List<Plan> plans) {
        StringBuilder sb = new StringBuilder();
        for (Plan p : plans) {
            sb.append(Bundle.getMessage(p.directionsSet ? "SectionsFromBlocksLineSet" : "SectionsFromBlocksLineManual",
                    p.block.getDisplayName(), p.entryPoints.size())).append('\n');
        }
        return sb.toString();
    }
}
