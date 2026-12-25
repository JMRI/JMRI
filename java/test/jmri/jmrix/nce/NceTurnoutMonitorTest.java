package jmri.jmrix.nce;

import jmri.Turnout;
import jmri.TurnoutManager;
import jmri.util.JUnitUtil;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class NceTurnoutMonitorTest {

    private NceTrafficControlScaffold tcis = null;

    @Test
    public void testCTor() {
        NceTurnoutMonitor t = new NceTurnoutMonitor(tcis);
        Assert.assertNotNull("exists",t);
    }

    /**
     * A turnout locked against cabs can still be moved from JMRI, and one a
     * cab moves is put back where JMRI has it.
     */
    @Test
    public void testLockedTurnoutMovesForJmriNotForACab() {
        NceSystemConnectionMemo memo = new NceSystemConnectionMemo();
        memo.setNceTrafficController(tcis);
        tcis.setCommandOptions(NceTrafficController.OPTION_2006);
        tcis.csm = new NceCmdStationMemory();
        memo.store(new NceTurnoutManager(memo), TurnoutManager.class);
        Turnout t = memo.getTurnoutManager().provideTurnout("NT1");
        t.setFeedbackMode(Turnout.MONITORING);
        t.setCommandedState(Turnout.CLOSED);
        NceTurnoutMonitor monitor = new NceTurnoutMonitor(tcis);
        try {
            Assert.assertNotNull("polls the command station", monitor.pollMessage());
            monitor.reply(memory(true));
            JUnitUtil.waitFor(() -> t.getKnownState() == Turnout.CLOSED, "seen closed");
            t.setLocked(Turnout.TABLE_LOCK_HOLDER, Turnout.CABLOCKOUT | Turnout.PUSHBUTTONLOCKOUT, true);

            int sent = tcis.outbound.size();
            t.setCommandedState(Turnout.THROWN);
            Assert.assertEquals("thrown from JMRI: one message", sent + 1, tcis.outbound.size());
            Assert.assertEquals("AD 00 01 04 00", tcis.outbound.lastElement().toString());
            monitor.reply(memory(false));
            JUnitUtil.waitFor(() -> t.getKnownState() == Turnout.THROWN, "seen thrown");
            Assert.assertEquals("nothing more sent", sent + 1, tcis.outbound.size());

            // a cab closes it
            monitor.reply(memory(true));
            JUnitUtil.waitFor(() -> tcis.outbound.size() == sent + 2, "put back");
            Assert.assertEquals("AD 00 01 04 00", tcis.outbound.lastElement().toString());
            Assert.assertEquals(Turnout.THROWN, t.getCommandedState());
        } finally {
            monitor.turnoutUpdateValid = false;
        }
    }

    /** The command station's memory for turnouts 1 to 128, all thrown but perhaps turnout 1. */
    private NceReply memory(boolean firstClosed) {
        NceReply r = new NceReply(tcis);
        for (int i = 0; i < 16; i++) {
            r.setElement(i, i == 0 && firstClosed ? 1 : 0);
        }
        return r;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        tcis = new NceTrafficControlScaffold();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.clearShutDownManager(); // put in place because AbstractMRTrafficController implementing subclass was not terminated properly
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(NceTurnoutMonitorTest.class);

}
