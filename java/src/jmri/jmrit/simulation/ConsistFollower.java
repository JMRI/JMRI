package jmri.jmrit.simulation;

import java.beans.PropertyChangeListener;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.annotation.Nonnull;
import javax.annotation.concurrent.Immutable;

import jmri.Consist;
import jmri.ConsistListListener;
import jmri.ConsistListener;
import jmri.ConsistManager;
import jmri.DccLocoAddress;
import jmri.InstanceManager;
import jmri.InvokeOnAnyThread;
import jmri.InvokeOnGuiThread;
import jmri.LocoAddress;
import jmri.util.ThreadingUtil;

/**
 * The consists JMRI has made, whichever connection made them, for the
 * simulator to follow.
 * <p>
 * Each connection makes a consist its own way: the Internal connection by
 * writing CV19 through an operations mode programmer, others by command
 * station packets or slot links the simulator doesn't see. So this reads the
 * consists themselves, from every {@link ConsistManager}. It reads them again
 * whenever a consist manager's list changes, any consist reports on a change,
 * or a consist manager is added (the Internal connection makes its own when
 * the Consist Tool first asks for it). Not every connection reports
 * the same way, so every report leads to a full read.
 * <p>
 * Consists are changed and read on the Swing thread (GUI thread); the result
 * is handed on from there.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.3
 */
final class ConsistFollower {

    /**
     * Where a loco is in a consist.
     */
    @Immutable
    static final class Member {

        final DccLocoAddress consist;
        final boolean advanced;
        final boolean reversed;

        /**
         * @param consist  the consist address
         * @param advanced true for an advanced consist (the decoder holds the
         *                 consist address in CV19), false for one the command
         *                 station keeps
         * @param reversed true if the loco runs reversed in the consist
         */
        Member(@Nonnull DccLocoAddress consist, boolean advanced, boolean reversed) {
            this.consist = consist;
            this.advanced = advanced;
            this.reversed = reversed;
        }

        /**
         * @return the CV19 an advanced consist puts in the decoder
         */
        int cv19() {
            return (consist.getNumber() & 0x7F) | (reversed ? 0x80 : 0);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Member)) {
                return false;
            }
            Member m = (Member) o;
            return consist.equals(m.consist) && advanced == m.advanced && reversed == m.reversed;
        }

        @Override
        public int hashCode() {
            return Objects.hash(consist, advanced, reversed);
        }

        @Override
        public String toString() {
            return consist + (advanced ? " advanced" : " command station") + (reversed ? " reversed" : "");
        }
    }

    /**
     * Told of every loco in a consist, by its own address, each time the
     * consists are read.
     */
    interface Target {

        void consistsRead(@Nonnull Map<DccLocoAddress, Member> members);
    }

    private final Target target;
    private final Set<ConsistManager> managers = new HashSet<>();
    private final Set<Consist> consists = new HashSet<>();
    private final ConsistListListener listListener = this::changed;
    private final ConsistListener consistListener = (LocoAddress address, int status) -> changed();
    private final PropertyChangeListener managersListener = e -> changed();
    private boolean started;

    ConsistFollower(@Nonnull Target target) {
        this.target = target;
    }

    /**
     * Start following, and read the consists now.
     */
    @InvokeOnAnyThread
    void start() {
        ThreadingUtil.runOnGUIEventually(() -> {
            if (!started) {
                started = true;
                InstanceManager.addPropertyChangeListener(InstanceManager.getListPropertyName(ConsistManager.class),
                        managersListener);
            }
            read();
        });
    }

    /**
     * Stop following.
     */
    @InvokeOnAnyThread
    void stop() {
        ThreadingUtil.runOnGUIEventually(() -> {
            if (started) {
                started = false;
                InstanceManager.removePropertyChangeListener(
                        InstanceManager.getListPropertyName(ConsistManager.class), managersListener);
            }
            for (ConsistManager m : managers) {
                m.removeConsistListListener(listListener);
            }
            managers.clear();
            for (Consist c : consists) {
                c.removeConsistListener(consistListener);
            }
            consists.clear();
        });
    }

    private void changed() {
        ThreadingUtil.runOnGUIEventually(() -> {
            if (started) {
                read();
            }
        });
    }

    @InvokeOnGuiThread
    private void read() {
        Map<DccLocoAddress, Member> members = new HashMap<>();
        Set<ConsistManager> nowManagers = new HashSet<>(InstanceManager.getList(ConsistManager.class));
        for (ConsistManager m : nowManagers) {
            if (managers.add(m)) {
                m.addConsistListListener(listListener);
            }
        }
        Set<Consist> nowConsists = new HashSet<>();
        for (ConsistManager m : nowManagers) {
            for (LocoAddress a : m.getConsistList()) {
                Consist c = m.getConsist(a);
                if (c == null) {
                    continue;
                }
                nowConsists.add(c);
                if (consists.add(c)) {
                    c.addConsistListener(consistListener);
                }
                DccLocoAddress address = c.getConsistAddress();
                boolean advanced = c.getConsistType() == Consist.ADVANCED_CONSIST;
                for (DccLocoAddress loco : c.getConsistList()) {
                    members.put(loco, new Member(address, advanced, !c.getLocoDirection(loco)));
                }
            }
        }
        for (Consist c : consists) {
            if (!nowConsists.contains(c)) {
                c.removeConsistListener(consistListener);
            }
        }
        consists.retainAll(nowConsists);
        target.consistsRead(members);
    }
}
