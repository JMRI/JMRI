package jmri.jmrix.roco.z21.simulator.simulatedtrains;

import jmri.jmrix.lenz.xnetsimulator.simulatedtrains.XNetSimulatedSpeedSource;
import jmri.jmrix.roco.z21.simulator.Z21SimulatorAdapter;

/**
 * Speed commands for simulated trains from a Z21 Simulator connection: what
 * each loco is told by the XpressNet messages the simulated Z21 receives
 * (LAN_X), read as the XpressNet speed source reads an XpressNet Simulator's.
 * <p>
 * The Z21's LAN_X_SET_LOCO_DRIVE is XpressNet's locomotive speed and direction
 * message (0xE4, then 0x10, 0x12 or 0x13 for 14, 28 or 128 speed steps, the
 * address high and low bytes, then RVVVVVVV), with an address of 128 or more
 * sent with the two highest bits of its high byte set; LAN_X_SET_STOP (0x80)
 * stops every loco.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@javax.annotation.concurrent.ThreadSafe
public class Z21SimulatedSpeedSource extends XNetSimulatedSpeedSource implements Z21SimulatorAdapter.MessageListener {
}
