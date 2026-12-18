package jmri.progdebugger;

import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.annotation.Nonnull;

import jmri.AddressedProgrammer;
import jmri.managers.DefaultProgrammerManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Provides an implementation of ProgrammerManager for the debug programmer. It
 * will consistently return the same ProgDebugger instance for a given request.
 * <p>
 * It uses the DefaultProgrammerManager to handle the service mode operations.
 *
 * @see jmri.managers.DefaultProgrammerManager
 * @author Bob Jacobsen Copyright (C) 2002
 */
public class DebugProgrammerManager extends DefaultProgrammerManager {

    public DebugProgrammerManager() {
        super(new ProgDebugger());
    }

    public DebugProgrammerManager(jmri.SystemConnectionMemo memo) {
        super(new ProgDebugger(), memo);
    }

    /**
     * Save the mapping from addresses to Programmer objects. Short addresses
     * are saved as negative numbers.
     */
    HashMap<Integer, ProgDebugger> opsProgrammers = new HashMap<>();

    @Override
    protected AddressedProgrammer getConcreteAddressedProgrammer(boolean pLongAddress, int pAddress) {
        int address = pAddress;
        if (!pLongAddress) {
            address = -address;
        }
        // look for an existing entry by getting something from hash table
        ProgDebugger saw = opsProgrammers.get(address);
        if (saw != null) {
            log.debug("return existing ops-mode programmer {} {}", pAddress, pLongAddress);
            return saw;
        }
        // if not, save a new one & return it
        opsProgrammers.put(address, saw = new ProgDebugger(pLongAddress, pAddress));
        saw.owner = this;
        log.debug("return new ops-mode programmer {} {}", pAddress, pLongAddress);
        return saw;
    }

    /**
     * Told of each CV written through one of this manager's addressed
     * (operations mode) programmers, as a decoder on the main would receive
     * it; used by the simulated trains to follow consists JMRI builds.
     *
     * @since 5.19.3
     */
    @FunctionalInterface
    public interface AddressedWriteListener {

        /**
         * @param longAddress true for a long (4-digit) address
         * @param address     the loco address written to
         * @param cv          the CV number
         * @param value       the value written
         */
        void cvWritten(boolean longAddress, int address, int cv, int value);
    }

    private final List<AddressedWriteListener> writeListeners = new CopyOnWriteArrayList<>();

    /**
     * @param listener to be told of each CV written through an addressed
     *                 programmer
     * @since 5.19.3
     */
    public void addAddressedWriteListener(@Nonnull AddressedWriteListener listener) {
        writeListeners.add(listener);
    }

    /**
     * @param listener to be told no more
     * @since 5.19.3
     */
    public void removeAddressedWriteListener(@Nonnull AddressedWriteListener listener) {
        writeListeners.remove(listener);
    }

    /** A CV written through one of this manager's addressed programmers. */
    void written(boolean longAddress, int address, int cv, int value) {
        for (AddressedWriteListener l : writeListeners) {
            l.cvWritten(longAddress, address, cv, value);
        }
    }

    @Override
    protected AddressedProgrammer reserveConcreteAddressedProgrammer(boolean pLongAddress, int pAddress) {
        return null;
    }

    /**
     * Debug programmer does provide Ops Mode
     *
     * @return true
     */
    @Override
    public boolean isAddressedModePossible() {
        return true;
    }

    private static final Logger log = LoggerFactory.getLogger(DebugProgrammerManager.class);
}
