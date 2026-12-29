package jmri.jmrix.nce;

import jmri.Turnout;
import jmri.implementation.AbstractTurnoutTestBase;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 * Tests for the jmri.jmrix.nce.NceTurnout class
 *
 * @author Bob Jacobsen
 */
public class NceTurnoutTest extends AbstractTurnoutTestBase {

    private NceTrafficControlScaffold tcis = null;

    @BeforeEach
    @Override
    public void setUp() {
        super.setUp();
        // prepare an interface
        tcis = new NceTrafficControlScaffold();

        t = new NceTurnout(tcis, "NT", 4);
    }

    @AfterEach
    @Override
    public void tearDown() {
        // prepare an interface
        if (tcis !=null ) tcis.terminateThreads();
        super.tearDown();
    }

    @Override
    public int numListeners() {
        return tcis.numListeners();
    }

    @Test
    @SuppressWarnings("all") // suppressing "Comparing identical expressions" for this test only as we want to do runtime test
    public void testLockCoding() {
        Assert.assertTrue(Turnout.CABLOCKOUT != Turnout.PUSHBUTTONLOCKOUT);
        
        // test for proper bit coding, needed because CABLOCKOUT | PUSHBUTTONLOCKOUT is used for "both"
        Assert.assertTrue( (Turnout.CABLOCKOUT & Turnout.PUSHBUTTONLOCKOUT) == 0);
    }

    @Test
    public void testCanLockModes() {
        // prepare an interface, dropping old one
        if (tcis !=null ) tcis.terminateThreads();
        tcis = new NceTrafficControlScaffold() {
            @Override
            public int getUsbSystem() { return NceTrafficController.USB_SYSTEM_NONE; }
        };

        Turnout t1 = new NceTurnout(tcis, "NT", 4);
        
        // by default, none
        Assert.assertTrue( ! t1.canLock(Turnout.PUSHBUTTONLOCKOUT));
        Assert.assertTrue( ! t1.canLock(Turnout.CABLOCKOUT));
        Assert.assertTrue( ! t1.canLock(Turnout.CABLOCKOUT | Turnout.PUSHBUTTONLOCKOUT));
        
        t1.setFeedbackMode(Turnout.MONITORING);

        // with MONITORING, just CABLOCKOUT
        Assert.assertTrue( ! t1.canLock(Turnout.PUSHBUTTONLOCKOUT));
        Assert.assertTrue( t1.canLock(Turnout.CABLOCKOUT));
        Assert.assertTrue( t1.canLock(Turnout.CABLOCKOUT | Turnout.PUSHBUTTONLOCKOUT));
        
        // add a decoder
        t1.setDecoderName(t1.getValidDecoderNames()[1]);  // [0] is the "unknown" NONE entry
        Assert.assertTrue( t1.canLock(Turnout.PUSHBUTTONLOCKOUT));
        Assert.assertTrue( t1.canLock(Turnout.CABLOCKOUT));
        Assert.assertTrue( t1.canLock(Turnout.CABLOCKOUT | Turnout.PUSHBUTTONLOCKOUT));
    }

    @Test
    public void testHardwareLockoutStaysWhileAnyHolderAsks() {
        // with MONITORING feedback an NCE turnout has a cab lockout
        t.setFeedbackMode(Turnout.MONITORING);
        t.setCommandedState(Turnout.CLOSED);
        Assert.assertTrue("cab lockout possible", t.canLock(Turnout.CABLOCKOUT));

        t.setLocked("holder A", Turnout.CABLOCKOUT, true);
        t.setLocked("holder B", Turnout.CABLOCKOUT, true);
        t.setLocked("holder A", Turnout.CABLOCKOUT, false);
        Assert.assertTrue("cab lockout kept for B", t.getLocked(Turnout.CABLOCKOUT));

        t.setLocked(Turnout.CABLOCKOUT, false);
        Assert.assertTrue("setLocked without a holder doesn't release B's lockout",
                t.getLocked(Turnout.CABLOCKOUT));

        t.unlock("holder B");
        Assert.assertFalse("unlocking B releases its lockout too", t.getLocked(Turnout.CABLOCKOUT));
        Assert.assertFalse("not locked", t.isLocked());
    }

    /**
     * A turnout that can be locked against cabs is locked in that way only:
     * JMRI can still move it. One that can't is locked against JMRI.
     */
    @Test
    public void testALockAgainstCabsLeavesJmriInControl() {
        t.setFeedbackMode(Turnout.MONITORING);
        t.setCommandedState(Turnout.CLOSED);
        t.setLocked("a Route", Turnout.CABLOCKOUT | Turnout.PUSHBUTTONLOCKOUT, true);
        Assert.assertTrue("locked", t.isLocked());
        Assert.assertTrue("by the Route", t.isLockedBy("a Route"));
        Assert.assertEquals("not against JMRI", java.util.Set.of(), t.getLockHolders());
        Assert.assertEquals(java.util.Set.of("a Route"), t.getLockoutHolders());
        t.setCommandedState(Turnout.THROWN);
        Assert.assertEquals("moved", Turnout.THROWN, t.getCommandedState());
        checkThrownMsgSent();

        // Dispatcher's Hold Turnouts locks it against JMRI, as before
        Assert.assertTrue(t.lock("Dispatcher", Turnout.THROWN));
        t.setCommandedState(Turnout.CLOSED);
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("Turnout " + t.getDisplayName() + " not set ");
        Assert.assertEquals("held", Turnout.THROWN, t.getCommandedState());
        t.unlock("Dispatcher");
        Assert.assertTrue("the Route's lock stays", t.isLocked());

        t.setLocked("a Route", Turnout.CABLOCKOUT | Turnout.PUSHBUTTONLOCKOUT, false);
        Assert.assertFalse(t.isLocked());
        Assert.assertEquals(java.util.Set.of(), t.getLockoutHolders());

        t.setFeedbackMode(Turnout.DIRECT);
        t.setLocked("a Route", Turnout.CABLOCKOUT | Turnout.PUSHBUTTONLOCKOUT, true);
        t.setCommandedState(Turnout.CLOSED);
        jmri.util.JUnitAppender.assertWarnMessageStartsWith("Turnout " + t.getDisplayName() + " not set ");
        Assert.assertEquals("no lockouts: locked against JMRI", Turnout.THROWN, t.getCommandedState());

        // locked again once it has a lockout, it is locked in that way instead
        t.setFeedbackMode(Turnout.MONITORING);
        t.setLocked("a Route", Turnout.CABLOCKOUT | Turnout.PUSHBUTTONLOCKOUT, true);
        t.setCommandedState(Turnout.CLOSED);
        Assert.assertEquals(Turnout.CLOSED, t.getCommandedState());
    }

    @Test
    public void testUnlockAllReleasesTheHardwareLockout() {
        t.setFeedbackMode(Turnout.MONITORING);
        t.setCommandedState(Turnout.CLOSED);
        t.setLocked("holder A", Turnout.CABLOCKOUT, true);
        t.setLocked("holder B", Turnout.CABLOCKOUT, true);
        Assert.assertTrue("cab lockout on", t.getLocked(Turnout.CABLOCKOUT));

        t.unlockAll();
        Assert.assertFalse("cab lockout released", t.getLocked(Turnout.CABLOCKOUT));
        Assert.assertFalse("not locked", t.isLocked());
    }

    @Test
    public void testCabLockoutAsBeforeHolders() {
        t.setFeedbackMode(Turnout.MONITORING);
        t.setLocked(Turnout.CABLOCKOUT, true);
        Assert.assertTrue("cab lockout on", t.getLocked(Turnout.CABLOCKOUT));
        t.setLocked(Turnout.CABLOCKOUT, false);
        Assert.assertFalse("cab lockout off", t.getLocked(Turnout.CABLOCKOUT));

        t.setLocked("holder A", Turnout.CABLOCKOUT, true);
        t.setFeedbackMode(Turnout.DIRECT);
        Assert.assertFalse("a change of feedback mode releases the cab lockout", t.getLocked(Turnout.CABLOCKOUT));
        t.setFeedbackMode(Turnout.MONITORING);
        Assert.assertFalse("and it stays released", t.getLocked(Turnout.CABLOCKOUT));
    }

    @Override
    public void checkThrownMsgSent() {
        Assert.assertTrue("message sent", tcis.outbound.size() > 0);
        // 2004 eprom output:
        // Assert.assertEquals("content", "93 02 81 FE 7F", tcis.outbound.elementAt(tcis.outbound.size()-1).toString());  // THROWN message
        Assert.assertEquals("content",
                "AD 00 04 04 00", tcis.outbound.elementAt(tcis.outbound.size() - 1).toString());  // THROWN message
    }

    @Override
    public void checkClosedMsgSent() {
        Assert.assertTrue("message sent", tcis.outbound.size() > 0);
        // 2004 eprom output:
        //Assert.assertEquals("content", "93 02 81 FF 7E", tcis.outbound.elementAt(tcis.outbound.size()-1).toString());  // CLOSED message
        Assert.assertEquals("content",
                "AD 00 04 03 00", tcis.outbound.elementAt(tcis.outbound.size() - 1).toString());  // CLOSED message
    }

}
