package jmri.jmrit.trainrecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import jmri.Block;
import jmri.BlockPower;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.PowerManager;
import jmri.PowerManagerScaffold;
import jmri.TrainRecord.SpeedCommand;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests of {@link PowerCuts}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class PowerCutsTest {

    private static final long S = 1_000_000_000L;
    private final Block block = new Block("IB1", "A");
    private PowerManager power;
    private BlockPower blockPower;

    private static SpeedCommand speed(float setting, boolean forward, long nanos) {
        return new SpeedCommand(new DccLocoAddress(3, false), setting, forward, false, nanos,
                java.time.Instant.EPOCH);
    }

    private void set(int state) throws JmriException {
        power.setPower(state);
        BlockPower.State known = state == PowerManager.OFF ? BlockPower.State.UNPOWERED : BlockPower.State.POWERED;
        JUnitUtil.waitFor(() -> blockPower.getPower(block) == known, "power is " + known);
    }

    private static List<String> written(List<SpeedCommand> commands, long zero) {
        List<String> list = new ArrayList<>();
        for (SpeedCommand c : commands) {
            list.add(c.getSpeedSetting() + (c.isForward() ? " fwd " : " rev ") + (c.getTimeNanos() - zero));
        }
        return list;
    }

    @Test
    public void testPowerNotKnown() {
        List<SpeedCommand> commands = List.of(speed(0.5f, true, 0));
        assertSame(commands, PowerCuts.obeyed(commands, block));
        assertEquals(9 * S, PowerCuts.sureUntil(block, S, 9 * S));
        assertFalse(PowerCuts.anyBetween(List.of(block), 0, Long.MAX_VALUE));
    }

    @Test
    public void testStillOff() throws JmriException {
        set(PowerManager.OFF);
        long off = blockPower.getCuts(block).get(0).getFromNanos();
        List<SpeedCommand> commands = List.of(speed(0.5f, true, off - 2 * S), speed(0.8f, false, off + S));
        assertEquals(List.of("0.5 fwd " + -2 * S, "-1.0 fwd 0", "-1.0 rev " + S),
                written(PowerCuts.obeyed(commands, block), off), "it stands from then, whatever it is told");
        assertEquals(off, PowerCuts.sureUntil(block, off - S, off + 9 * S));
        assertEquals(off + S, PowerCuts.sureUntil(block, off + S, off + 9 * S), "entered while power was off");
        assertEquals(off - S, PowerCuts.sureUntil(block, off - 2 * S, off - S), "asked about a time before it");
        assertTrue(PowerCuts.anyBetween(List.of(block), off + S, off + 2 * S));
        assertFalse(PowerCuts.anyBetween(List.of(block), off - 2 * S, off - S));
    }

    @Test
    public void testBackOn() throws JmriException {
        set(PowerManager.OFF);
        set(PowerManager.ON);
        BlockPower.Cut cut = blockPower.getCuts(block).get(0);
        long off = cut.getFromNanos();
        long on = cut.getToNanos();
        assertEquals(List.of("0.5 fwd " + -S, "-1.0 fwd 0", "0.5 fwd " + (on - off)),
                written(PowerCuts.obeyed(List.of(speed(0.5f, true, off - S)), block), off),
                "from rest to the speed it was last told");
        assertEquals(List.of("0.5 fwd " + -S, "-1.0 fwd 0", "-1.0 fwd " + (on - off) / 2, "0.0 fwd " + (on - off),
                "0.3 fwd " + (on - off + S)),
                written(PowerCuts.obeyed(List.of(speed(0.5f, true, off - S), speed(0f, true, off + (on - off) / 2),
                        speed(0.3f, true, on + S)), block), off), "told to stop meanwhile");
        assertEquals(off, PowerCuts.sureUntil(block, off - S, on + 9 * S), "it may not have gone on by itself");
        assertEquals(on + 9 * S, PowerCuts.sureUntil(block, on + S, on + 9 * S), "entered since");
        assertTrue(PowerCuts.anyBetween(List.of(block), off - S, on + S));
        assertFalse(PowerCuts.anyBetween(List.of(block), on + S, on + 2 * S));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initInternalSensorManager();
        power = new PowerManagerScaffold();
        InstanceManager.store(power, PowerManager.class);
        blockPower = InstanceManager.getDefault(BlockPower.class);
    }

    @AfterEach
    public void tearDown() {
        blockPower.dispose();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
