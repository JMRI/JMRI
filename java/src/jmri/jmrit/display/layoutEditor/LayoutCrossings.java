package jmri.jmrit.display.layoutEditor;

import java.util.LinkedHashSet;
import java.util.Set;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.InstanceManager;
import jmri.jmrit.display.EditorManager;

/**
 * Finds the Blocks whose track crosses that of a Block on the level, as the
 * Layout Editor panels have it: a train in one is in the way of a train in the
 * other, though the two never share a Block.
 * <ul>
 * <li>At a level crossing with a Block for each of its tracks, the Block of
 * the other track.</li>
 * <li>At a double crossover with a Block for each of its four legs, while it
 * isn't set for its straight ways: its two diagonals, A to C and B to D,
 * cross, so for the Block of either end of one, the Blocks of the other.</li>
 * </ul>
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public final class LayoutCrossings {

    private LayoutCrossings() {
    }

    /**
     * @param block a Block
     * @return the Blocks whose track crosses its track, as double crossovers
     *         lie now; empty if there are none
     */
    @Nonnull
    public static Set<Block> getBlocksCrossing(@Nonnull Block block) {
        Set<Block> found = new LinkedHashSet<>();
        if (!InstanceManager.containsDefault(EditorManager.class)) {
            return found;
        }
        for (LayoutEditor panel : InstanceManager.getDefault(EditorManager.class).getAll(LayoutEditor.class)) {
            for (LayoutTrack track : panel.getLayoutTracks()) {
                if (track instanceof LevelXing) {
                    LevelXing crossing = (LevelXing) track;
                    addAcross(block, blocks(crossing.getLayoutBlockAC()), blocks(crossing.getLayoutBlockBD()), found);
                } else if (track instanceof LayoutDoubleXOver) {
                    LayoutDoubleXOver crossover = (LayoutDoubleXOver) track;
                    if (crossover.getState() != crossover.getContinuingSense()) {
                        addAcross(block, blocks(crossover.getLayoutBlock(), crossover.getLayoutBlockC()),
                                blocks(crossover.getLayoutBlockB(), crossover.getLayoutBlockD()), found);
                    }
                }
            }
        }
        return found;
    }

    /*
     * Add the Blocks of the way that crosses the one a Block is in; none where
     * a Block is in both, as Blocks can't then keep trains on the two apart.
     */
    private static void addAcross(Block block, Set<Block> one, Set<Block> other, Set<Block> found) {
        if (java.util.Collections.disjoint(one, other)) {
            if (one.contains(block)) {
                found.addAll(other);
            } else if (other.contains(block)) {
                found.addAll(one);
            }
        }
    }

    private static Set<Block> blocks(@CheckForNull LayoutBlock... layoutBlocks) {
        Set<Block> blocks = new LinkedHashSet<>();
        for (LayoutBlock lb : layoutBlocks) {
            if (lb != null && lb.getBlock() != null) {
                blocks.add(lb.getBlock());
            }
        }
        return blocks;
    }
}
