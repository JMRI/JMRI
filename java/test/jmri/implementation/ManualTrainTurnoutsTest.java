package jmri.implementation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.Set;

import jmri.*;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for {@link ManualTrainTurnouts}.
 * <p>
 * Blocks A - B - C - D in a line, 500 mm each, with turnout IT1 in B, closed
 * for C and thrown for E, and turnout IT2 in C, closed for D and thrown for F.
 * The train came from A.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ManualTrainTurnoutsTest {

    private Block a;
    private Block b;
    private Block c;
    private Block d;
    private Block e;
    private Block f;
    private Turnout t1;
    private Turnout t2;
    private TrainRecord train;
    private ManualTrainTurnouts turnouts;

    @Test
    public void testOnTheMoveThoseInItsBlockAreHeld() {
        update(Set.of(b), true, null, Set.of(b, c));
        assertEquals(Map.of(t1, Turnout.CLOSED), turnouts.getHeld(train), "not the one in the Block ahead");
        assertEquals("manual train \"Up Freight\"", t1.getLockHolders().iterator().next().toString());
        ThreadingUtil.runOnLayout(() -> t1.setCommandedState(Turnout.THROWN));
        assertEquals(Turnout.CLOSED, t1.getKnownState());
        JUnitAppender.assertWarnMessageStartsWith("Turnout IT1 not set");

        // stopped, short of C: its driver sets the road
        update(Set.of(b), false, null, Set.of(b, c));
        assertTrue(turnouts.getHeld(train).isEmpty());
        ThreadingUtil.runOnLayout(() -> t1.setCommandedState(Turnout.THROWN));
        assertEquals(Turnout.THROWN, t1.getKnownState());
        // on the move again, it is held as it lies now
        update(Set.of(b), true, null, Set.of(b, e));
        assertEquals(Map.of(t1, Turnout.THROWN), turnouts.getHeld(train));
    }

    @Test
    public void testStandingRightAcrossItItIsHeld() {
        update(Set.of(a, b, c), false, null, Set.of(a, b, c, d));
        assertEquals(Map.of(t1, Turnout.CLOSED), turnouts.getHeld(train), "in A, B and C: on the one in B");
        update(Set.of(b, c), false, null, Set.of(b, c, d));
        assertTrue(turnouts.getHeld(train).isEmpty(), "in B and C: it may be clear of it in B");
    }

    @Test
    public void testWhereItsUnseenStockMayBe() {
        // its loco in C, and the rest of it, that detection can't see, may be in B and A
        ThreadingUtil.runOnLayout(() -> turnouts.update(train, Set.of(c), Set.of(c, b, a), true, null, Set.of(a, b, c, d)));
        assertEquals(Map.of(t1, Turnout.CLOSED, t2, Turnout.CLOSED), turnouts.getHeld(train), "on the move");
        ThreadingUtil.runOnLayout(() -> turnouts.update(train, Set.of(c), Set.of(c, b, a), false, null, Set.of(a, b, c, d)));
        assertTrue(turnouts.getHeld(train).isEmpty(), "standing, it isn't sure that any is under it");
    }

    @Test
    public void testAheadOnlyWhereItCannotStopShort() {
        // 100 mm into B, so C is 400 mm on and D 900 mm
        update(Set.of(b), true, new ManualTrainTurnouts.Reach(b, a, 100.0, 400.0), Set.of(b, c));
        assertEquals(Set.of(t1), turnouts.getHeld(train).keySet(), "it can stop short of C");
        update(Set.of(b), true, new ManualTrainTurnouts.Reach(b, a, 100.0, 401.0), Set.of(b, c));
        assertEquals(Set.of(t1, t2), turnouts.getHeld(train).keySet(), "it can't");
        update(Set.of(b), true, new ManualTrainTurnouts.Reach(b, a, 100.0, 401.0), Set.of(b));
        assertEquals(Set.of(t1), turnouts.getHeld(train).keySet(), "another holds C: it is stopped short of it");
    }

    /**
     * A turnout changed from outside JMRI is on its way back: it stays held,
     * in the position it was, whatever it reads meanwhile.
     */
    @Test
    public void testHeldAsItWasThoughItReadsOtherwise() {
        update(Set.of(b), true, null, Set.of(b, c));
        ThreadingUtil.runOnLayout(() -> ((AbstractTurnout) t1).newKnownState(Turnout.INCONSISTENT));
        update(Set.of(b), true, null, Set.of(b));
        assertEquals(Map.of(t1, Turnout.CLOSED), turnouts.getHeld(train));
        ThreadingUtil.runOnLayout(() -> {
            ((AbstractTurnout) t1).newKnownState(Turnout.THROWN);
            // looked at before it is commanded back
            turnouts.update(train, Set.of(b), Set.of(b), true, null, Set.of(b, e));
        });
        assertEquals(Map.of(t1, Turnout.CLOSED), turnouts.getHeld(train));
        JUnitUtil.waitFor(() -> t1.getKnownState() == Turnout.CLOSED, "put back");
        JUnitAppender.assertWarnMessageStartsWith("Turnout IT1 was set");
    }

    @Test
    public void testOneSetAgainstTheTrainIsNotHeld() {
        // the train is in A and is to run to C, but the turnout in B is set for E: it can be put right
        JUnitUtil.setBeanStateAndWait(t1, Turnout.THROWN);
        update(Set.of(c), true, null, Set.of(c, d));
        assertEquals(Set.of(t2), turnouts.getHeld(train).keySet());
        assertFalse(t1.isLocked());
    }

    @Test
    public void testLetGoOf() {
        update(Set.of(b, c), true, null, Set.of(b, c, d));
        assertTrue(t1.isLocked() && t2.isLocked());
        update(Set.of(c, d), true, null, Set.of(c, d));
        assertFalse(t1.isLocked(), "behind it now");
        assertTrue(t2.isLocked());
        ThreadingUtil.runOnLayout(() -> turnouts.release(train));
        assertFalse(t2.isLocked());
        assertTrue(turnouts.getHeld(train).isEmpty());
        update(Set.of(b), true, null, Set.of(b, c));
        ThreadingUtil.runOnLayout(() -> turnouts.release(train));
        assertFalse(t1.isLocked());
    }

    @Test
    public void testAnotherHoldersLockIsLeft() {
        ThreadingUtil.runOnLayout(() -> t1.lock("a Route", Turnout.CLOSED));
        update(Set.of(b), true, null, Set.of(b, c));
        assertEquals(2, t1.getLockHolders().size());
        update(Set.of(b), false, null, Set.of(b, c));
        assertEquals(Set.of("a Route"), t1.getLockHolders());
    }

    @Test
    public void testOneUnlockedByAUserIsLeftToHim() {
        update(Set.of(b), true, null, Set.of(b, c));
        ThreadingUtil.runOnLayout(() -> t1.unlockAll()); // as the Turnout Table does
        update(Set.of(b), true, null, Set.of(b, c));
        assertFalse(t1.isLocked(), "not locked again");
        assertTrue(turnouts.getHeld(train).isEmpty());
        ThreadingUtil.runOnLayout(() -> t1.setCommandedState(Turnout.THROWN));
        update(Set.of(b), true, null, Set.of(b, e));
        assertFalse(t1.isLocked(), "nor as it lies now");
        update(Set.of(a), true, null, Set.of(a, b));
        update(Set.of(b), true, null, Set.of(b, e));
        assertEquals(Map.of(t1, Turnout.THROWN), turnouts.getHeld(train), "on it again, it is held");
    }

    private void update(Set<Block> in, boolean moving, ManualTrainTurnouts.Reach reach, Set<Block> mine) {
        ThreadingUtil.runOnLayout(() -> turnouts.update(train, in, in, moving, reach, mine));
    }

    private static Block block(String name) {
        Block block = new Block("IB" + name, name);
        block.setLength(500);
        return block;
    }

    private static void join(Block one, Block other, Turnout t, int position) {
        one.addPath(t == null ? new Path(other, Path.EAST, Path.WEST)
                : new Path(other, Path.EAST, Path.WEST, new BeanSetting(t, position)));
        other.addPath(new Path(one, Path.WEST, Path.EAST));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initInternalTurnoutManager();
        t1 = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT1");
        t2 = InstanceManager.getDefault(TurnoutManager.class).provideTurnout("IT2");
        JUnitUtil.setBeanStateAndWait(t1, Turnout.CLOSED);
        JUnitUtil.setBeanStateAndWait(t2, Turnout.CLOSED);
        a = block("A");
        b = block("B");
        c = block("C");
        d = block("D");
        e = block("E");
        f = block("F");
        join(a, b, null, 0);
        join(b, c, t1, Turnout.CLOSED);
        join(b, e, t1, Turnout.THROWN);
        join(c, d, t2, Turnout.CLOSED);
        join(c, f, t2, Turnout.THROWN);
        train = InstanceManager.getDefault(TrainRecordManager.class).newRecord("Up Freight");
        turnouts = new ManualTrainTurnouts();
    }

    @AfterEach
    public void tearDown() {
        ThreadingUtil.runOnLayout(() -> turnouts.release(train));
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
