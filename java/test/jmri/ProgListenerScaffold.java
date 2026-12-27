/* ProgListenerScaffold.java */
package jmri;

/**
 * Scaffold implementation of Programmer Listener interface for testing.
 *
 * <hr>
 * This file is part of JMRI.
 * <p>
 * JMRI is free software; you can redistribute it and/or modify it under the
 * terms of version 2 of the GNU General Public License as published by the Free
 * Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @see jmri.Programmer
 * @author Paul Bender Copyright (C) 2013
 */
public class ProgListenerScaffold implements ProgListener {

    public ProgListenerScaffold() {
        rcvdInvoked = 0;
        rcvdValue = -1;
        rcvdStatus = -1;
        wasOnRightThread = false;
    }

    /**
     * {@inheritDoc}
     * <p>
     * Synchronized with the getters, so a test on another thread that waits for
     * the count of replies never reads the rest of a reply still being recorded.
     */
    @Override
    public synchronized void programmingOpReply(int value, int status) {
        rcvdValue = value;
        rcvdStatus = status;
        wasOnRightThread = jmri.util.ThreadingUtil.isGUIThread();
        rcvdInvoked++;
    }

    private int rcvdValue;
    private int rcvdStatus;
    private int rcvdInvoked;
    private boolean wasOnRightThread;

    public synchronized int getRcvdValue() {
        return rcvdValue;
    }

    public synchronized int getRcvdStatus() {
        return rcvdStatus;
    }

    public synchronized int getRcvdInvoked() {
        return rcvdInvoked;
    }

    public synchronized boolean wasRightThread() {
        return wasOnRightThread;
    }

}
