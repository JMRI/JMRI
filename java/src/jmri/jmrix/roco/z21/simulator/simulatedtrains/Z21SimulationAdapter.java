package jmri.jmrix.roco.z21.simulator.simulatedtrains;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.InvokeOnAnyThread;
import jmri.SystemConnectionMemo;
import jmri.jmrit.simulation.SimulatedDetectorOutput;
import jmri.jmrit.simulation.SimulatedSpeedSource;
import jmri.jmrit.simulation.SimulationAdapter;
import jmri.jmrix.ConnectionConfig;
import jmri.jmrix.ConnectionConfigManager;
import jmri.jmrix.roco.z21.simulator.Z21SimulatorAdapter;

import org.openide.util.lookup.ServiceProvider;

/**
 * The Z21's part in simulated trains: for each Z21 Simulator connection, the
 * speed commands its simulated Z21 receives. Its sensors are set as any
 * simulator connection's are. A connection to a real Z21 is never offered,
 * nor is a simulator whose Simulated trains setting leaves it out.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = SimulationAdapter.class)
public class Z21SimulationAdapter implements SimulationAdapter {

    /** The speed source of each simulator, made once, when first offered. */
    private static final Map<Z21SimulatorAdapter, Z21SimulatedSpeedSource> SOURCES = new WeakHashMap<>();

    /**
     * @param simulator a Z21 Simulator connection's simulated Z21
     * @return the speed source following it
     */
    @Nonnull
    public static Z21SimulatedSpeedSource speedSource(@Nonnull Z21SimulatorAdapter simulator) {
        synchronized (SOURCES) {
            return SOURCES.computeIfAbsent(simulator, s -> {
                Z21SimulatedSpeedSource source = new Z21SimulatedSpeedSource();
                s.addMessageListener(source);
                return source;
            });
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Nonnull
    @InvokeOnAnyThread
    public List<SimulatedSpeedSource> getSpeedSources() {
        List<SimulatedSpeedSource> list = new ArrayList<>();
        for (Z21SimulatorAdapter s : simulators()) {
            list.add(speedSource(s));
        }
        return list;
    }

    /**
     * {@inheritDoc}
     * <p>
     * None: the simulated Z21 reports no detectors of its own.
     */
    @Override
    @Nonnull
    @InvokeOnAnyThread
    public List<SimulatedDetectorOutput> getDetectorOutputs() {
        return new ArrayList<>();
    }

    private static List<Z21SimulatorAdapter> simulators() {
        List<Z21SimulatorAdapter> list = new ArrayList<>();
        ConnectionConfigManager ccm = InstanceManager.getNullableDefault(ConnectionConfigManager.class);
        if (ccm == null) {
            return list;
        }
        for (ConnectionConfig c : ccm.getConnections()) {
            if (c.getAdapter() instanceof Z21SimulatorAdapter) {
                Z21SimulatorAdapter s = (Z21SimulatorAdapter) c.getAdapter();
                SystemConnectionMemo memo = s.getSystemConnectionMemo();
                if (s.isForSimulatedTrains() && memo != null
                        && InstanceManager.getList(SystemConnectionMemo.class).contains(memo)) {
                    list.add(s);
                }
            }
        }
        return list;
    }
}
