package jmri.jmrix.tams.simulator.simulatedtrains;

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
import jmri.jmrix.tams.simulator.SimulatorAdapter;

import org.openide.util.lookup.ServiceProvider;

/**
 * TAMS's part in simulated trains: for each TAMS Simulator connection, the
 * speed commands its simulated command station receives. Its sensors are set
 * as any simulator connection's are. A connection to a real command station is
 * never offered, nor is a simulator whose Simulated trains setting leaves it
 * out.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
@ServiceProvider(service = SimulationAdapter.class)
public class TamsSimulationAdapter implements SimulationAdapter {

    /** The speed source of each simulator, made once, when first offered. */
    private static final Map<SimulatorAdapter, TamsSimulatedSpeedSource> SOURCES = new WeakHashMap<>();

    /**
     * @param simulator a TAMS Simulator connection's simulated command station
     * @return the speed source following it
     */
    @Nonnull
    public static TamsSimulatedSpeedSource speedSource(@Nonnull SimulatorAdapter simulator) {
        synchronized (SOURCES) {
            return SOURCES.computeIfAbsent(simulator, s -> {
                TamsSimulatedSpeedSource source = new TamsSimulatedSpeedSource();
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
        for (SimulatorAdapter s : simulators()) {
            list.add(speedSource(s));
        }
        return list;
    }

    /**
     * {@inheritDoc}
     * <p>
     * None: the simulated command station reports no detectors of its own.
     */
    @Override
    @Nonnull
    @InvokeOnAnyThread
    public List<SimulatedDetectorOutput> getDetectorOutputs() {
        return new ArrayList<>();
    }

    private static List<SimulatorAdapter> simulators() {
        List<SimulatorAdapter> list = new ArrayList<>();
        ConnectionConfigManager ccm = InstanceManager.getNullableDefault(ConnectionConfigManager.class);
        if (ccm == null) {
            return list;
        }
        for (ConnectionConfig c : ccm.getConnections()) {
            if (c.getAdapter() instanceof SimulatorAdapter) {
                SimulatorAdapter s = (SimulatorAdapter) c.getAdapter();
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
