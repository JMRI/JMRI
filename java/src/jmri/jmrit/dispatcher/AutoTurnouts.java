package jmri.jmrit.dispatcher;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.Block;
import jmri.EntryPoint;
import jmri.InstanceManager;
import jmri.Section;
import jmri.Transit;
import jmri.Turnout;
import jmri.NamedBean.DisplayOptions;
import jmri.jmrit.display.layoutEditor.ConnectivityUtil;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.jmrit.display.layoutEditor.LayoutDoubleXOver;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.jmrit.display.layoutEditor.LayoutLHXOver;
import jmri.jmrit.display.layoutEditor.LayoutRHXOver;
import jmri.jmrit.display.layoutEditor.LayoutSlip;
import jmri.jmrit.display.layoutEditor.LayoutTrack;
import jmri.jmrit.display.layoutEditor.LayoutTrackExpectedState;
import jmri.jmrit.display.layoutEditor.LayoutTraverser;
import jmri.jmrit.display.layoutEditor.LayoutTurnout;
import jmri.jmrit.display.layoutEditor.LayoutTurntable;
import jmri.jmrit.display.layoutEditor.PositionablePoint;
import jmri.jmrit.display.layoutEditor.TrackSegment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles automatic checking and setting of turnouts when Dispatcher allocates
 * a Section in a specific direction.
 * <p>
 * This file is part of JMRI.
 * <p>
 * JMRI is open source software; you can redistribute it and/or modify it under
 * the terms of version 2 of the GNU General Public License as published by the
 * Free Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @author Dave Duchamp Copyright (C) 2008-2009
 */
public class AutoTurnouts {

    public AutoTurnouts(DispatcherFrame d) {
        _dispatcher = d;
    }

    private static final DisplayOptions USERSYS = DisplayOptions.USERNAME_SYSTEMNAME;
    private final String closedText = InstanceManager.turnoutManagerInstance().getClosedText();
    private final String thrownText = InstanceManager.turnoutManagerInstance().getThrownText();

    // operational variables
    protected DispatcherFrame _dispatcher = null;

    /**
     * Check that all turnouts are correctly set for travel in the designated
     * Section to the next Section. NOTE: This method requires use of the
     * connectivity stored in a Layout Editor panel.
     *
     * NOTE: This method removes the need to specify the LayoutEditor panel.
     *
     * @param s           the section to check
     * @param seqNum      sequence number for the section
     * @param nextSection the following section
     * @param at          the associated train
     * @param prevSection the prior section
     * @param useTurnoutConnectionDelay true if the turnout connection delay should be applied
     * @return list of turnouts and their expected states if affected turnouts are correctly set; null otherwise.
     */
    protected List<LayoutTrackExpectedState<LayoutTurnout>> checkTurnoutsInSection(Section s, int seqNum, Section nextSection,
            ActiveTrain at, Section prevSection, boolean useTurnoutConnectionDelay) {
        return turnoutUtil(s, seqNum, nextSection, at, false, false, prevSection, useTurnoutConnectionDelay);
    }


    /**
     * Set all turnouts for travel in the designated Section to the next
     * Section.
     *
     * Checks that all turnouts are correctly set for travel in this Section to
     * the next Section, and sets any turnouts that are not correct. The Section
     * must be FREE to set its turnouts. Testing for FREE only occurs if a
     * command needs to be issued. For a command to be issued to set a turnout,
     * the Block containing that turnout must be unoccupied. NOTE: This method
     * does not wait for turnout feedback--it assumes the turnout will be set
     * correctly if a command is issued.
     *
     * NOTE: This method removes the need to specify the LayoutEditor panel.
     *
     *
     * @param s                  the section to check
     * @param seqNum             sequence number for the section
     * @param nextSection        the following section
     * @param at                 the associated train
     * @param trustKnownTurnouts true to trust known turnouts
     * @param prevSection        the prior section
     * @param useTurnoutConnectionDelay true if the turnout connection delay should be applied
     *
     * @return list of turnouts and their expected states if affected turnouts are correctly set or commands have been
     *         issued to set any that aren't set correctly; null if a needed
     *         command could not be issued because the turnout's Block is
     *         occupied
     */
    protected List<LayoutTrackExpectedState<LayoutTurnout>> setTurnoutsInSection(Section s, int seqNum, Section nextSection,
            ActiveTrain at, boolean trustKnownTurnouts,  Section prevSection, boolean useTurnoutConnectionDelay) {
        return turnoutUtil(s, seqNum, nextSection, at, trustKnownTurnouts, true, prevSection, useTurnoutConnectionDelay);
    }

    protected Turnout checkStateAgainstList(List<LayoutTrackExpectedState<LayoutTurnout>> turnoutList) {
        if (turnoutList != null) {
            for (LayoutTrackExpectedState<LayoutTurnout> tes : turnoutList) {
                Turnout to = tes.getObject().getTurnout();
                int setting = tes.getExpectedState();
                if (tes.getObject() instanceof LayoutSlip) {
                    setting = ((LayoutSlip) tes.getObject()).getTurnoutState(tes.getExpectedState());
                }
                if (to.getKnownState() != setting) {
                    return to;
                }
                if (tes.getObject() instanceof LayoutSlip) {
                    //Look at the state of the second turnout in the slip
                    setting = ((LayoutSlip) tes.getObject()).getTurnoutBState(tes.getExpectedState());
                    to = ((LayoutSlip) tes.getObject()).getTurnoutB();
                    if (to.getKnownState() != setting) {
                        return to;
                    }
                } else {
                    // and of a second turnout, such as the far end of a crossover
                    Turnout second = secondTurnout(tes.getObject(), to);
                    if (second != null && second.getKnownState() != secondSetting(tes.getObject(), setting)) {
                        return second;
                    }
                }
             }
        }
        return null;
    }

    /**
     * Internal method implementing the above two methods Returns 'true' if
     * turnouts are set correctly, 'false' otherwise If 'set' is 'true' this
     * routine will attempt to set the turnouts, if 'false' it reports what it
     * finds.
     */
    private List<LayoutTrackExpectedState<LayoutTurnout>> turnoutUtil(Section s, int seqNum, Section nextSection,
          ActiveTrain at, boolean trustKnownTurnouts, boolean set, Section prevSection, boolean useTurnoutConnectionDelay ) {
        log.trace("{}:Checking LayoutTrackExpectedState Section[{}]  NextSection[{}] PrevSection[{}]",
                at.getTrainName(), (s != null) ? s.getDisplayName() : "null",
                nextSection== null ? "Null" : nextSection.getDisplayName(),
                prevSection == null ? "Null" : prevSection.getDisplayName());
        // initialize response structure
        List<LayoutTrackExpectedState<LayoutTurnout>> turnoutListForAllocatedSection = new ArrayList<>();
        // validate input and initialize
        Transit tran = at.getTransit();
        if ((s == null) || (seqNum > tran.getMaxSequence()) || (!tran.containsSection(s))) {
            log.error("Invalid argument when checking or setting turnouts in Section.");
            return null;
        }
        int direction = at.getAllocationDirectionFromSectionAndSeq(s, seqNum);
        if (direction == 0) {
            log.error("Invalid Section/sequence arguments when checking or setting turnouts");
            return null;
        }
        // Did have this set to include SignalMasts as part of the && statement
        //Sections created using Signal masts will generally only have a single entry/exit point.
        // check for no turnouts in this section
        if (_dispatcher.getSignalType() == DispatcherFrame.SIGNALHEAD && (s.getForwardEntryPointList().size() <= 1) && (s.getReverseEntryPointList().size() <= 1)) {
            log.debug("No entry points lists");
            // no possibility of turnouts
            return turnoutListForAllocatedSection;
        }
        // initialize connectivity utilities and beginning block pointers
        EntryPoint entryPt = null;
        if (prevSection != null) {
            entryPt = s.getEntryPointFromSection(prevSection, direction);
        } else if (!s.containsBlock(at.getStartBlock())) {
            entryPt = s.getEntryPointFromBlock(at.getStartBlock(), direction);
        }
        EntryPoint exitPt = null;
        if (nextSection != null) {
            exitPt = s.getExitPointToSection(nextSection, direction);
        }
        Block curBlock;         // must be in the section
        Block prevBlock = null; // must start outside the section or be null
        int curBlockSeqNum;     // sequence number of curBlock in Section
        if (entryPt != null) {
            curBlock = entryPt.getBlock();
            prevBlock = entryPt.getFromBlock();
            curBlockSeqNum = s.getBlockSequenceNumber(curBlock);
        } else if ( !at.isAllocationReversed() && s.containsBlock(at.getStartBlock())) {
            curBlock = at.getStartBlock();
            curBlockSeqNum = s.getBlockSequenceNumber(curBlock);
            //Get the previous block so that we can set the turnouts in the current block correctly.
            if (direction == Section.FORWARD) {
                prevBlock = s.getBlockBySequenceNumber(curBlockSeqNum - 1);
            } else if (direction == Section.REVERSE) {
                prevBlock = s.getBlockBySequenceNumber(curBlockSeqNum + 1);
            }
        } else if (at.isAllocationReversed() && s.containsBlock(at.getEndBlock())) {
            curBlock = at.getEndBlock();
            curBlockSeqNum = s.getBlockSequenceNumber(curBlock);
            //Get the previous block so that we can set the turnouts in the current block correctly.
            if (direction == Section.REVERSE) {
                prevBlock = s.getBlockBySequenceNumber(curBlockSeqNum + 1);
            } else if (direction == Section.FORWARD) {
                prevBlock = s.getBlockBySequenceNumber(curBlockSeqNum - 1);
            }
        } else {

            //if (_dispatcher.getSignalType() == DispatcherFrame.SIGNALMAST) {
            //    //This can be considered normal where SignalMast Logic is used.
            //    return true;
            //}
            // this is an error but is it? It only happens when system is under stress
            // which would point to a threading issue.
            try {
                log.error("[{}]direction[{}] Section[{}]Error in turnout check/set request - initial Block[{}] and Section[{}] mismatch",
                        at.getActiveTrainName(),at.isAllocationReversed(),s.getDisplayName(USERSYS),
                        at.getStartBlock().getUserName(),at.getEndBlock().getDisplayName(USERSYS));
            } catch (Exception ex ) {
                log.warn("Exception while creating log error : {}", ex.getLocalizedMessage());
            }
            return turnoutListForAllocatedSection;
        }

        Block nextBlock = null;
        // may be either in the section or the first block in the next section
        int nextBlockSeqNum = -1;   // sequence number of nextBlock in Section (-1 indicates outside Section)
        if (exitPt != null && curBlock == exitPt.getBlock()) {
            // next Block is outside of the Section
            nextBlock = exitPt.getFromBlock();
        } else {
            // next Block is inside the Section
            if (direction == Section.FORWARD) {
                nextBlock = s.getBlockBySequenceNumber(curBlockSeqNum + 1);
                nextBlockSeqNum = curBlockSeqNum + 1;
            } else if (direction == Section.REVERSE) {
                nextBlock = s.getBlockBySequenceNumber(curBlockSeqNum - 1);
                nextBlockSeqNum = curBlockSeqNum - 1;
            }
            if ((nextBlock == null &&
                    ((!at.isAllocationReversed() && curBlock != at.getEndBlock()) ||
                            (at.isAllocationReversed() && curBlock != at.getStartBlock())))) {
                log.error("[{}]Error in block sequence numbers when setting/checking turnouts.",
                        curBlock.getDisplayName(USERSYS));
                return null;
            }
        }

        List<LayoutTrackExpectedState<LayoutTurnout>> turnoutList;
        // get turnouts by Block
        boolean turnoutsOK = true;

        var layoutBlockManger = InstanceManager.getDefault(jmri.jmrit.display.layoutEditor.LayoutBlockManager.class);
        // with no entry point, the first Block is the one the train is standing in (its start, or its end when reversed)
        boolean standingBlock = (entryPt == null);
        while (curBlock != null) {
            /* The turnouts in the Block the train is standing in are checked, not set, while the Block is
             occupied: the train may be standing on them. With no previous Block the way it came in is not
             known, so the turnouts it needs are those every way into the Block in this direction agrees on.
             */
            log.trace("curBlock {}: PrevBlock[{}]", curBlock.getDisplayName(),
                    prevBlock == null ?   "Null" : prevBlock.getDisplayName());
            ConnectivityUtil connection = null;
            var blockName = curBlock.getUserName();
            if (blockName != null) {
                var lblock = layoutBlockManger.getLayoutBlock(blockName);
                if (lblock != null) {
                    var panel = lblock.getMaxConnectedPanel();
                    if (panel != null) {
                        connection = new ConnectivityUtil(panel);
                    }
                }
            }
            if (connection == null) {
                turnoutList = new ArrayList<>();
            } else if (prevBlock != null) {
                // note turnouts for turntables are added to the list in getTurnoutList
                turnoutList = connection.getTurnoutList(curBlock, prevBlock, nextBlock, true);
            } else {
                turnoutList = standingBlockTurnouts(connection, s, direction, curBlock, nextBlock);
            }
            // loop over turnouts checking and optionally setting turnouts
            for (int i = 0; i < turnoutList.size(); i++) {
                Turnout to = turnoutList.get(i).getObject().getTurnout();
                if (to == null ) {
                    // this should not happen due to prior selection
                    log.error("Found null Turnout reference at {}: {}", i, turnoutList.get(i).getObject());
                    continue; // move to next loop, what else can we do?
                }
                // save for return
                turnoutListForAllocatedSection.add(turnoutList.get(i));
                int setting = turnoutList.get(i).getExpectedState();
                if (turnoutList.get(i).getObject() instanceof LayoutSlip) {
                    setting = ((LayoutSlip) turnoutList.get(i).getObject()).getTurnoutState(turnoutList.get(i).getExpectedState());
                }
                if (standingBlock) {
                    if (!standingBlockTurnoutOK(turnoutList.get(i), setting, set, s, curBlock, at, useTurnoutConnectionDelay)) {
                        turnoutsOK = false;
                    }
                    continue;
                }
                // check, and set if asked to, as the Options say
                if (!checkOrSetTurnout(turnoutList.get(i).getObject(), to, setting, trustKnownTurnouts, set,
                        s, curBlock, at, useTurnoutConnectionDelay)) {
                    turnoutsOK = false;
                }
                if (turnoutList.get(i).getObject() instanceof LayoutSlip) {
                    // the second turnout of the slip, by the same rules
                    LayoutSlip slip = (LayoutSlip) turnoutList.get(i).getObject();
                    if (!checkOrSetTurnout(slip, slip.getTurnoutB(), slip.getTurnoutBState(turnoutList.get(i).getExpectedState()),
                            trustKnownTurnouts, set, s, curBlock, at, useTurnoutConnectionDelay)) {
                        turnoutsOK = false;
                    }
                } else {
                    // a second turnout, such as the far end of a crossover worked by two addresses, by the same rules
                    LayoutTurnout lt = turnoutList.get(i).getObject();
                    Turnout second = secondTurnout(lt, to);
                    if (second != null && !checkOrSetTurnout(lt, second, secondSetting(lt, setting),
                            trustKnownTurnouts, set, s, curBlock, at, useTurnoutConnectionDelay)) {
                        turnoutsOK = false;
                    }
                }
            }
            standingBlock = false;
            if (turnoutsOK) {
                // move to next Block if any
                if (nextBlockSeqNum >= 0) {
                    prevBlock = curBlock;
                    curBlock = nextBlock;
                    if ((exitPt != null) && (curBlock == exitPt.getBlock())) {
                        // next block is outside of the Section
                        nextBlock = exitPt.getFromBlock();
                        nextBlockSeqNum = -1;
                    } else {
                        if (direction == Section.FORWARD) {
                            nextBlockSeqNum++;
                        } else {
                            nextBlockSeqNum--;
                        }
                        nextBlock = s.getBlockBySequenceNumber(nextBlockSeqNum);
                        if (nextBlock == null) {
                            // there is no next Block
                            nextBlockSeqNum = -1;
                        }
                    }
                } else {
                    curBlock = null;
                }
            } else {
                curBlock = null;
            }
        }
        if (turnoutsOK) {
            return turnoutListForAllocatedSection;
        }
        return null;
    }

    /**
     * Check one turnout of a train's route and, if asked to, set it.
     * <p>
     * The turnout is a layout turnout's own, or the second (B) turnout of a
     * slip; {@code layoutTurnout} is the layout track it belongs to, which
     * decides whether it may be changed now
     * ({@link #checkTurnoutsCanBeSet}). When setting, a turnout is commanded
     * only if it may be changed: with Trust Known Turnouts off, whatever its
     * known state; with it on, only if it is not already as needed. When only
     * checking, it must already be as needed.
     *
     * @param layoutTurnout              the layout track the turnout belongs to
     * @param to                         the turnout
     * @param setting                    the state the route needs
     * @param trustKnownTurnouts         true to leave a turnout known to be as needed
     * @param set                        true to set the turnout, false only to check it
     * @param s                          the Section being allocated
     * @param b                          the Block the turnout is in
     * @param at                         the train
     * @param useTurnoutConnectionDelay  true to send the command at the connection's interval
     * @return true if the turnout is as needed or has been commanded to be;
     *         false if it is not and could not be set now
     */
    boolean checkOrSetTurnout(LayoutTurnout layoutTurnout, Turnout to, int setting, boolean trustKnownTurnouts,
            boolean set, Section s, Block b, ActiveTrain at, boolean useTurnoutConnectionDelay) {
        boolean asNeeded = to.getKnownState() == setting;
        if (!set || (trustKnownTurnouts && asNeeded)) {
            if (asNeeded) {
                log.debug("{}: turnout {} already {}", at.getTrainName(), to.getDisplayName(USERSYS),
                        (setting == Turnout.CLOSED ? closedText : thrownText));
            }
            return asNeeded;
        }
        if (asNeeded && s.getState() == Section.FREE && b.getState() == Block.OCCUPIED) {
            // a train is standing on it, as one that ran on past the end of the Section before can be: it is not
            // commanded again under the train
            log.debug("{}: turnout {} already {}, its Block occupied: not commanded again", at.getTrainName(),
                    to.getDisplayName(USERSYS), (setting == Turnout.CLOSED ? closedText : thrownText));
            return true;
        }
        if (!checkTurnoutsCanBeSet(layoutTurnout, setting, s, b, at)) {
            return false;
        }
        if (!lockAllows(to, setting, at)) {
            return false;
        }
        // the panel sets a turnout's second turnout with it: it must be free to follow
        Turnout second = secondTurnout(layoutTurnout, to);
        if (second != null && !lockAllows(second, secondSetting(layoutTurnout, setting), at)) {
            return false;
        }
        log.debug("{}: turnout {} commanded to {}", at.getTrainName(), to.getDisplayName(USERSYS),
                (setting == Turnout.CLOSED ? closedText : thrownText));
        if (useTurnoutConnectionDelay) {
            to.setCommandedStateAtInterval(setting);
        } else {
            to.setCommandedState(setting);
        }
        try {
            Thread.sleep(100);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } //TODO: Check if this is needed, shouldnt turnout delays be handled at a lower level.
        return true;
    }

    /**
     * The turnouts needed to leave the Block a train is standing in for the
     * next Block, when the way it came into the Block is not known. Each entry
     * into the Block in this direction gives a list; a turnout is needed only
     * if every entry needs it, in the same state. A turnout whose state depends
     * on which track of the Block the train is on is left out: see
     * {@link #dependsOnTrackOfBlock}.
     *
     * @param connection the connectivity of the Block's panel
     * @param s          the Section being allocated
     * @param direction  the direction of travel through the Section
     * @param curBlock   the Block the train is standing in
     * @param nextBlock  the Block the train goes to next, or null if none
     * @return the turnouts and their states, in order; empty if none can be
     *         worked out
     */
    private List<LayoutTrackExpectedState<LayoutTurnout>> standingBlockTurnouts(ConnectivityUtil connection,
            Section s, int direction, Block curBlock, Block nextBlock) {
        List<LayoutTrackExpectedState<LayoutTurnout>> result = null;
        if (nextBlock == null) {
            return new ArrayList<>();
        }
        LayoutBlockManager layoutBlocks = InstanceManager.getDefault(LayoutBlockManager.class);
        LayoutBlock standing = layoutBlocks.getLayoutBlock(curBlock);
        List<EntryPoint> entries = (direction == Section.FORWARD) ? s.getForwardEntryPointList()
                : s.getReverseEntryPointList();
        for (EntryPoint ep : entries) {
            if (ep.getBlock() != curBlock || ep.getFromBlock() == null) {
                continue;
            }
            List<LayoutTrackExpectedState<LayoutTurnout>> fromEntry
                    = connection.getTurnoutList(curBlock, ep.getFromBlock(), nextBlock, true);
            LayoutBlock from = layoutBlocks.getLayoutBlock(ep.getFromBlock());
            fromEntry.removeIf(needed -> {
                if (dependsOnTrackOfBlock(needed.getObject(), standing, from)) {
                    log.debug("Turnout {} joins two tracks of Block {}: the train may be on either, so it is not checked",
                            needed.getObject().getTurnoutName(), curBlock.getDisplayName());
                    return true;
                }
                return false;
            });
            if (result == null) {
                result = new ArrayList<>(fromEntry);
            } else {
                result.removeIf(needed -> fromEntry.stream().noneMatch(e -> e.getObject() == needed.getObject()
                        && e.getExpectedState().equals(needed.getExpectedState())));
            }
        }
        if (result == null) {
            log.debug("Block {} has no entry in this direction, its turnouts are not checked", curBlock.getDisplayName());
            return new ArrayList<>();
        }
        return result;
    }

    /**
     * Whether the state a turnout needs, for a train leaving the Block it is
     * standing in, depends on which track of the Block the train is on.
     * <p>
     * It does where a plain turnout joins two tracks that both carry on in the
     * Block and the train runs through it from one of them to its throat. The
     * list of turnouts through the Block gives such a turnout the state for
     * the track the Block's entry leads along, which is the wrong one for a
     * train standing on the other; and which the train is on is not known.
     * <p>
     * It does not where the train comes to the turnout at its throat: that is
     * so when the track from the throat leads, by track segments and anchor
     * points alone, out of the Block to the Block the entry is from. Where the
     * throat's track meets another turnout, a crossing or the end of the track
     * first, which way the train meets the turnout is not worked out, and it
     * is taken to depend. Crossovers and slips are not judged here.
     *
     * @param turnout  the turnout
     * @param standing the Block the train is standing in, as the panel has it; may be null
     * @param from     the Block the entry into it is from, as the panel has it; may be null
     * @return true if the turnout's state can't be told without knowing which
     *         track the train is on
     */
    // package access for testing
    static boolean dependsOnTrackOfBlock(LayoutTurnout turnout, LayoutBlock standing, LayoutBlock from) {
        if (standing == null || !turnout.isTurnoutTypeTurnout()) {
            return false;
        }
        if (!legContinuesIn(turnout.getConnectB(), standing) || !legContinuesIn(turnout.getConnectC(), standing)) {
            return false; // a leg leaves the Block: the Blocks on the route say which leg
        }
        return !throatLeadsTo(turnout, standing, from);
    }

    private static boolean legContinuesIn(LayoutTrack leg, LayoutBlock block) {
        return (leg instanceof TrackSegment) && ((TrackSegment) leg).getLayoutBlock() == block;
    }

    /** Follow the track from a turnout's throat: does it leave the Block for the given Block? */
    private static boolean throatLeadsTo(LayoutTurnout turnout, LayoutBlock standing, LayoutBlock from) {
        LayoutTrack cameFrom = turnout;
        LayoutTrack track = turnout.getConnectA();
        // a Block has far fewer pieces of track than this: the limit is against a loop in a faulty panel
        for (int i = 0; i < 1000 && (track instanceof TrackSegment); i++) {
            TrackSegment segment = (TrackSegment) track;
            if (segment.getLayoutBlock() != standing) {
                return from != null && segment.getLayoutBlock() == from;
            }
            LayoutTrack end = (segment.getConnect1() == cameFrom) ? segment.getConnect2() : segment.getConnect1();
            if (!(end instanceof PositionablePoint)) {
                return false; // another turnout, a crossing, a turntable
            }
            PositionablePoint point = (PositionablePoint) end;
            cameFrom = point;
            track = (point.getConnect1() == segment) ? point.getConnect2() : point.getConnect1();
        }
        return false; // the end of the track
    }

    /**
     * Check, and set if it is safe, a turnout in the Block a train is standing
     * in. A turnout that is not known to be set right is changed only if the
     * Block is not occupied; otherwise the train may be standing on it, so the
     * Section is not allocated until the turnout is set by hand.
     *
     * @param tes      the turnout and the state it is needed in
     * @param setting  the state needed (for a slip, its first turnout)
     * @param set      true to set the turnout if it is safe, false to check only
     * @param s        the Section being allocated
     * @param curBlock the Block the train is standing in
     * @param at       the train
     * @param useTurnoutConnectionDelay true if the turnout connection delay should be applied
     * @return true if the turnout is set right, or has been commanded to be
     */
    // package access for testing
    boolean standingBlockTurnoutOK(LayoutTrackExpectedState<LayoutTurnout> tes, int setting, boolean set,
            Section s, Block curBlock, ActiveTrain at, boolean useTurnoutConnectionDelay) {
        List<Turnout> turnouts = new ArrayList<>();
        List<Integer> settings = new ArrayList<>();
        turnouts.add(tes.getObject().getTurnout());
        settings.add(setting);
        if (tes.getObject() instanceof LayoutSlip) {
            turnouts.add(((LayoutSlip) tes.getObject()).getTurnoutB());
            settings.add(((LayoutSlip) tes.getObject()).getTurnoutBState(tes.getExpectedState()));
        } else if (secondTurnout(tes.getObject(), tes.getObject().getTurnout()) != null) {
            turnouts.add(tes.getObject().getSecondTurnout());
            settings.add(secondSetting(tes.getObject(), setting));
        }
        boolean ok = true;
        for (int i = 0; i < turnouts.size(); i++) {
            Turnout to = turnouts.get(i);
            int needed = settings.get(i);
            if (to == null || to.getKnownState() == needed) {
                continue;
            }
            if (set && checkTurnoutsCanBeSet(tes.getObject(), needed, s, curBlock, at) && lockAllows(to, needed, at)) {
                log.debug("{}: turnout {} in starting Block commanded to {}", at.getTrainName(), to.getDisplayName(USERSYS),
                        (needed == Turnout.CLOSED ? closedText : thrownText));
                if (useTurnoutConnectionDelay) {
                    to.setCommandedStateAtInterval(needed);
                } else {
                    to.setCommandedState(needed);
                }
                continue;
            }
            jmri.util.LoggingUtil.warnOnce(log, "{}: turnout {} in {}, where the train is standing, is not set {} for its route;"
                    + " set it by hand to let the train go", at.getTrainName(), to.getDisplayName(USERSYS),
                    curBlock.getDisplayName(USERSYS), (needed == Turnout.CLOSED ? closedText : thrownText));
            String neededText = (needed == Turnout.CLOSED ? closedText : thrownText);
            at.setWaitingFor(Bundle.getMessage("WaitingForTurnout", to.getDisplayName()));
            if (retryWhenChanged(to, at)) {
                tellDispatcher(at, to, curBlock, neededText);
            }
            ok = false;
        }
        return ok;
    }

    /**
     * The second turnout of a turnout drawn on a panel, such as the far end of
     * a crossover worked by two addresses, which the panel sets with the
     * first.
     *
     * @param lt the turnout as drawn
     * @param to the turnout being set
     * @return its second turnout, if to is the first; the first, if to is the
     *         second; null if there is none, or for a slip
     */
    @CheckForNull
    static Turnout secondTurnout(@Nonnull LayoutTurnout lt, @CheckForNull Turnout to) {
        if (lt instanceof LayoutSlip || to == null) {
            return null;
        }
        Turnout first = lt.getTurnout();
        Turnout second = lt.getSecondTurnout();
        if (second == null || second == first) {
            return null;
        }
        if (to == first) {
            return second;
        }
        return to == second ? first : null;
    }

    /**
     * @param lt      the turnout as drawn
     * @param setting the position of one of its two turnouts
     * @return the position of the other that goes with it
     */
    static int secondSetting(@Nonnull LayoutTurnout lt, int setting) {
        return lt.isSecondTurnoutInverted() ? Turnout.invertTurnoutState(setting) : setting;
    }

    // the turnouts of allocated Sections, locked for their trains
    private final TurnoutHolds holds = new TurnoutHolds();

    TurnoutHolds getHolds() {
        return holds;
    }

    /**
     * Check that no lock stops a turnout being set for a train, and ready it to
     * be set. If something else has it locked the other way, the command would
     * be refused and the train sent over a turnout set against it; so the
     * Section is not allocated, and is tried again when the lock changes.
     */
    private boolean lockAllows(Turnout to, int setting, ActiveTrain at) {
        if (holds.canSet(to, setting, at)) {
            holds.aboutToSet(to, setting, at);
            return true;
        }
        at.setWaitingFor(Bundle.getMessage("WaitingForTurnout", to.getDisplayName()));
        if (retryWhenChanged(to, at)) {
            log.info("{}: waits for turnout {}, locked the other way by {}", at.getTrainName(), to.getDisplayName(),
                    to.getLockHolders());
        }
        return false;
    }

    // turnouts trains are waiting for, and the trains waiting for each
    private final java.util.Map<Turnout, java.util.Set<ActiveTrain>> awaitedTurnouts = new java.util.HashMap<>();
    private final java.beans.PropertyChangeListener awaitedTurnoutListener = this::awaitedTurnoutChanged;

    /**
     * Try again when a turnout a train is waiting for changes. Nothing else
     * would prompt it: the train's Block is occupied already and stays so, and
     * a train's first Section is not in the queue of allocation requests.
     *
     * @param to the turnout
     * @param at the train waiting for it
     * @return true if the train has just started waiting for the turnout,
     *         false if it was waiting for it already
     */
    private boolean retryWhenChanged(Turnout to, ActiveTrain at) {
        synchronized (awaitedTurnouts) {
            java.util.Set<ActiveTrain> trains = awaitedTurnouts.get(to);
            if (trains == null) {
                trains = new java.util.HashSet<>();
                awaitedTurnouts.put(to, trains);
                to.addPropertyChangeListener("KnownState", awaitedTurnoutListener);
                to.addPropertyChangeListener(Turnout.PROPERTY_LOCK_HOLDERS, awaitedTurnoutListener);
            }
            return trains.add(at);
        }
    }

    /**
     * Tell whoever is at the Dispatcher window that a train can't start
     * until a turnout is set by hand. The window doesn't wait for an answer,
     * so allocation carries on for the other trains. Nothing is shown where
     * there is no display.
     *
     * @param at         the train
     * @param to         the turnout it is waiting for
     * @param curBlock   the Block it is standing in
     * @param neededText the state the turnout is needed in, in words
     */
    private void tellDispatcher(ActiveTrain at, Turnout to, Block curBlock, String neededText) {
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            return;
        }
        String message = Bundle.getMessage("TurnoutUnderTrainMessage", at.getTrainName(), to.getDisplayName(),
                curBlock.getDisplayName(), neededText);
        jmri.util.ThreadingUtil.runOnGUIEventually(() -> jmri.util.swing.JmriJOptionPane.showMessageDialogNonModal(
                _dispatcher, message, Bundle.getMessage("TurnoutUnderTrainTitle"),
                jmri.util.swing.JmriJOptionPane.WARNING_MESSAGE, null));
    }

    private void awaitedTurnoutChanged(java.beans.PropertyChangeEvent e) {
        Turnout to = (Turnout) e.getSource();
        java.util.Set<ActiveTrain> trains;
        synchronized (awaitedTurnouts) {
            trains = awaitedTurnouts.remove(to);
            to.removePropertyChangeListener("KnownState", awaitedTurnoutListener);
            to.removePropertyChangeListener(Turnout.PROPERTY_LOCK_HOLDERS, awaitedTurnoutListener);
        }
        if (trains == null) {
            return;
        }
        for (ActiveTrain at : trains) {
            at.setWaitingFor(null); // said again if the turnout is still not right for it
            if (!_dispatcher.getActiveTrainsList().contains(at)) {
                continue; // terminated while waiting
            }
            if (at.getAllocatedSectionList().isEmpty()) {
                // its first Section: asked for again, as a failed first request is not kept
                at.initializeFirstAllocation();
            } else {
                _dispatcher.queueScanOfAllocationRequests();
            }
        }
    }

    /*
     * Check that the turnout is safe to change. A crossover lies in two or
     * more Blocks: it is not changed while any of them is occupied, or is in a
     * Section allocated to another train. The train's own Sections don't count:
     * a crossover between two Sections of its route is set for it when the
     * first is allocated, and again when the second is.
     */
    private boolean checkTurnoutsCanBeSet(LayoutTurnout layoutTurnout, int setting, Section s, Block b, ActiveTrain at) {
        if (layoutTurnout instanceof LayoutDoubleXOver) {
            LayoutDoubleXOver lds = (LayoutDoubleXOver) layoutTurnout;
            if ((lds.getLayoutBlock().getBlock().getState() == Block.OCCUPIED)
                    || (lds.getLayoutBlockB().getBlock().getState() == Block.OCCUPIED)
                    || (lds.getLayoutBlockC().getBlock().getState() == Block.OCCUPIED)
                    || (lds.getLayoutBlockD().getBlock().getState() == Block.OCCUPIED)) {
                log.debug("{}: turnout {} cannot be set to {} DoubleXOver occupied.",
                        at.getTrainName(),layoutTurnout.getTurnout().getDisplayName(),
                        (setting == Turnout.CLOSED ? closedText : thrownText));
                return(false);
            }
            if ((_dispatcher.blockAllocatedToAnotherTrain(lds.getLayoutBlock().getBlock(), at))
                    || (_dispatcher.blockAllocatedToAnotherTrain(lds.getLayoutBlockB().getBlock(), at))
                    || (_dispatcher.blockAllocatedToAnotherTrain(lds.getLayoutBlockC().getBlock(), at))
                    || (_dispatcher.blockAllocatedToAnotherTrain(lds.getLayoutBlockD().getBlock(), at))) {
                log.debug("{}: turnout {} cannot be set to {} DoubleXOver already allocated to another train.",
                        at.getTrainName(), layoutTurnout.getTurnout().getDisplayName(),
                        (setting == Turnout.CLOSED ? closedText : thrownText));
                return(false);
            }
        } else if (layoutTurnout instanceof LayoutRHXOver) {
            LayoutRHXOver lds = (LayoutRHXOver) layoutTurnout;
            if ((lds.getLayoutBlock().getBlock().getState() == Block.OCCUPIED)
                    || (lds.getLayoutBlockC().getBlock().getState() == Block.OCCUPIED)) {
                log.debug("{}: turnout {} cannot be set to {} RHXOver occupied.",
                        at.getTrainName(),layoutTurnout.getTurnout().getDisplayName(),
                        (setting == Turnout.CLOSED ? closedText : thrownText));
                return(false);
            }
            if ((_dispatcher.blockAllocatedToAnotherTrain(lds.getLayoutBlock().getBlock(), at))
                    || (_dispatcher.blockAllocatedToAnotherTrain(lds.getLayoutBlockC().getBlock(), at))) {
                log.debug("{}: turnout {} cannot be set to {} RHXOver already allocated to another train.",
                        at.getTrainName(), layoutTurnout.getTurnout().getDisplayName(),
                        (setting == Turnout.CLOSED ? closedText : thrownText));
                return(false);
            }
        } else if (layoutTurnout instanceof LayoutLHXOver) {
            LayoutLHXOver lds = (LayoutLHXOver) layoutTurnout;
            if ((lds.getLayoutBlockB().getBlock().getState() == Block.OCCUPIED)
                    || (lds.getLayoutBlockD().getBlock().getState() == Block.OCCUPIED)) {
                log.debug("{}: turnout {} cannot be set to {} LHXOver occupied.",
                        at.getTrainName(),layoutTurnout.getTurnout().getDisplayName(),
                        (setting == Turnout.CLOSED ? closedText : thrownText));
                return(false);
            }
            if ((_dispatcher.blockAllocatedToAnotherTrain(lds.getLayoutBlockB().getBlock(), at))
                    || (_dispatcher.blockAllocatedToAnotherTrain(lds.getLayoutBlockD().getBlock(), at))) {
                log.debug("{}: turnout {} cannot be set to {} RHXOver already allocated to another train.",
                        at.getTrainName(), layoutTurnout.getTurnout().getDisplayName(),
                        (setting == Turnout.CLOSED ? closedText : thrownText));
                return(false);
            }
        }

        if (s.getState() == Section.FREE && b.getState() != Block.OCCUPIED) {
            return true;
        }
        return false;
    }

    // how often, and how many times, to look whether turnouts set again have moved
    private static final int LOOK_AGAIN_MS = 250;
    private static final int MOST_LOOKS = 60;

    // true once Dispatcher has been disposed of
    private volatile boolean closed = false;

    /** Dispatcher is disposed of: no train waiting for its turnouts is run again. */
    void close() {
        closed = true;
    }

    // the trains whose turnouts are being set again
    private final java.util.Set<ActiveTrain> beingSetAgain = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** A turnout a train needs, the position it needs it in, and the Blocks a train stands in when on it. */
    private static final class Needed {
        private final Turnout turnout;
        private final int position;
        private final java.util.Set<LayoutBlock> over;

        Needed(Turnout turnout, int position, java.util.Set<LayoutBlock> over) {
            this.turnout = turnout;
            this.position = position;
            this.over = over;
        }

        Block occupiedBlock() {
            return over.stream().filter(java.util.Objects::nonNull).map(LayoutBlock::getBlock)
                    .filter(b -> b != null && b.getState() == Block.OCCUPIED).findFirst().orElse(null);
        }
    }

    /**
     * Before Dispatcher drives a train again that a person has driven: set the
     * turnouts of its Sections for it again, as that person may have changed
     * them, and when they are, go on. If one is not as the train needs it and
     * can't be set, because it is locked by something else, its Block is
     * occupied or it doesn't move, say so instead and leave the train as it is.
     *
     * @param at   the train
     * @param then what to do when its turnouts are as it needs them; done
     *             before this returns if they are already, and never if the
     *             train is terminated first
     */
    void setAgain(ActiveTrain at, Runnable then) {
        if (!beingSetAgain.add(at)) {
            return; // asked again before they have moved
        }
        List<Needed> all = neededAhead(at);
        List<Needed> toSet = new ArrayList<>();
        for (Needed n : all) {
            Block occupied = n.occupiedBlock();
            boolean canSet = holds.canSet(n.turnout, n.position, at);
            if (n.turnout.getKnownState() != n.position) {
                if (!canSet) {
                    tellNotSetAgain(at, n, Bundle.getMessage("TurnoutLockedBy", n.turnout.getLockHolders().stream()
                            .map(Object::toString).collect(java.util.stream.Collectors.joining(", "))));
                    return;
                }
                if (occupied != null) {
                    tellNotSetAgain(at, n, Bundle.getMessage("TurnoutBlockOccupied", occupied.getDisplayName()));
                    return;
                }
                toSet.add(n);
            } else if (!_dispatcher.getTrustKnownTurnouts() && canSet && occupied == null) {
                toSet.add(n);
            }
        }
        for (Needed n : toSet) {
            log.debug("{}: turnout {} set again", at.getTrainName(), n.turnout.getDisplayName(USERSYS));
            holds.aboutToSet(n.turnout, n.position, at);
            if (_dispatcher.getUseTurnoutConnectionDelay()) {
                n.turnout.setCommandedStateAtInterval(n.position);
            } else {
                n.turnout.setCommandedState(n.position);
            }
        }
        whenAllMoved(at, all, then, MOST_LOOKS);
    }

    private void whenAllMoved(ActiveTrain at, List<Needed> all, Runnable then, int looks) {
        if (closed || at.isTerminating()) {
            // the train is Dispatcher's no longer: started now, nothing would stop it
            log.debug("{}: terminated before its turnouts had moved", at.getTrainName());
            beingSetAgain.remove(at);
            return;
        }
        java.util.Optional<Needed> notYet = all.stream().filter(n -> n.turnout.getKnownState() != n.position).findFirst();
        if (!notYet.isPresent()) {
            beingSetAgain.remove(at);
            then.run();
        } else if (looks == 0) {
            tellNotSetAgain(at, notYet.get(), Bundle.getMessage("TurnoutHasNotMoved"));
        } else {
            jmri.util.ThreadingUtil.runOnLayoutDelayed(() -> whenAllMoved(at, all, then, looks - 1), LOOK_AGAIN_MS);
        }
    }

    /**
     * The turnouts of the Sections a train has yet to leave. One that two
     * Sections need is as the later needs it, and so is a turntable or
     * traverser, which has a turnout for each of its rays or slots.
     */
    private static List<Needed> neededAhead(ActiveTrain at) {
        java.util.Map<Object, Needed> needed = new java.util.LinkedHashMap<>();
        for (AllocatedSection as : at.getAllocatedSectionList()) {
            List<LayoutTrackExpectedState<LayoutTurnout>> response = as.getAutoTurnoutsResponse();
            if (as.getExited() || response == null) {
                continue;
            }
            for (LayoutTrackExpectedState<LayoutTurnout> tes : response) {
                LayoutTurnout lt = tes.getObject();
                Turnout to = lt.getTurnout();
                int state = tes.getExpectedState();
                java.util.Set<LayoutBlock> over = new java.util.LinkedHashSet<>(java.util.Arrays.asList(
                        lt.getLayoutBlock(), lt.getLayoutBlockB(), lt.getLayoutBlockC(), lt.getLayoutBlockD()));
                if (lt instanceof LayoutSlip) {
                    LayoutSlip slip = (LayoutSlip) lt;
                    needed.put(to, new Needed(to, slip.getTurnoutState(state), over));
                    needed.put(slip.getTurnoutB(), new Needed(slip.getTurnoutB(), slip.getTurnoutBState(state), over));
                    continue;
                }
                LayoutTrack moved = turntableOrTraverser(to);
                if (moved != null) {
                    needed.put(moved, new Needed(to, state, java.util.Collections.singleton(
                            moved instanceof LayoutTurntable ? ((LayoutTurntable) moved).getLayoutBlock()
                                    : ((LayoutTraverser) moved).getLayoutBlock())));
                    continue;
                }
                needed.put(to, new Needed(to, state, over));
                Turnout second = lt.getSecondTurnout();
                if (second != null) { // such as the far end of a crossover worked by two addresses
                    needed.put(second, new Needed(second,
                            lt.isSecondTurnoutInverted() ? Turnout.invertTurnoutState(state) : state, over));
                }
            }
        }
        needed.remove(null);
        return new ArrayList<>(needed.values());
    }

    /** The turntable or traverser that a turnout sends to one of its rays or slots; null if it does not. */
    private static LayoutTrack turntableOrTraverser(Turnout to) {
        for (LayoutEditor panel : InstanceManager.getDefault(jmri.jmrit.display.EditorManager.class)
                .getAll(LayoutEditor.class)) {
            for (LayoutTurntable turntable : panel.getLayoutTurntables()) {
                for (int i = 0; i < turntable.getNumberRays(); i++) {
                    if (turntable.getRayTurnout(i) == to) {
                        return turntable;
                    }
                }
            }
            for (LayoutTraverser traverser : panel.getLayoutTraversers()) {
                for (int i = 0; i < traverser.getNumberSlots(); i++) {
                    if (traverser.getSlotTurnout(i) == to) {
                        return traverser;
                    }
                }
            }
        }
        return null;
    }

    private void tellNotSetAgain(ActiveTrain at, Needed n, String why) {
        beingSetAgain.remove(at);
        String message = Bundle.getMessage("NotRunAgainMessage", at.getTrainName(), n.turnout.getDisplayName(),
                n.position == Turnout.CLOSED ? closedText : thrownText, why);
        log.warn("Not resumed: {}", message.replace('\n', ' '));
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            jmri.util.ThreadingUtil.runOnGUIEventually(() -> jmri.util.swing.JmriJOptionPane.showMessageDialogNonModal(
                    _dispatcher, message, Bundle.getMessage("NotRunAgainTitle"),
                    jmri.util.swing.JmriJOptionPane.WARNING_MESSAGE, null));
        }
    }

    private static final Logger log = LoggerFactory.getLogger(AutoTurnouts.class);
}
