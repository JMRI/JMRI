package jmri.jmris;

import java.beans.PropertyChangeListener;
import java.io.IOException;

import jmri.InstanceManager;
import jmri.JmriException;
import jmri.Timebase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Abstract interface between the JMRI (fast) clock and a network connection
 *
 * @author Paul Bender Copyright (C) 2013
 * @author Randall Wood Copyright (C) 2014
 */
abstract public class AbstractTimeServer {

    private static final Logger log = LoggerFactory.getLogger(AbstractTimeServer.class);
    protected PropertyChangeListener timeListener = null;
    protected Timebase timebase = null;

    public AbstractTimeServer(){
        this(InstanceManager.getDefault(Timebase.class));
    }

    public AbstractTimeServer(Timebase timebase){
        this.timebase = timebase;
    }

    /*
     * Protocol Specific Abstract Functions
     */
    abstract public void sendTime() throws IOException;

    abstract public void sendRate() throws IOException;

    abstract public void sendStatus() throws IOException;

    abstract public void sendErrorStatus() throws IOException;

    abstract public void parseTime(String statusString) throws JmriException, IOException;

    abstract public void parseRate(String statusString) throws JmriException, IOException;

    // wrapper around the clock control start and stop functions.
    public void startTime() {
        this.timebase.setRun(true);
    }

    public void stopTime() {
        this.timebase.setRun(false);
    }

    public void dispose() {
        if (this.timeListener != null) {
            stopListening();
            this.timeListener = null;
        }
        this.timebase = null;
    }

    // The listener is told of the time, the clock starting or stopping, and
    // a change of rate; addMinuteChangeListener alone hears only the time.
    private void startListening() {
        timebase.addMinuteChangeListener(timeListener);
        timebase.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RUN, timeListener);
        timebase.addPropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, timeListener);
    }

    private void stopListening() {
        timebase.removeMinuteChangeListener(timeListener);
        timebase.removePropertyChangeListener(Timebase.PROPERTY_CHANGE_RUN, timeListener);
        timebase.removePropertyChangeListener(Timebase.PROPERTY_CHANGE_RATE, timeListener);
    }

    public void listenToTimebase(boolean listen) {
        if (!listen && timeListener == null) {
            return; // nothing to do.
        }
        if (timeListener == null) {
            timeListener = evt -> {
                try {
                    if (evt.getPropertyName().equals("minutes")) {
                        sendTime();
                    } else if (evt.getPropertyName().equals("run")) {
                        sendStatus();
                    } else {
                        sendRate();
                    }
                } catch (IOException ex) {
                    log.warn("Unable to send message to client: {}", ex.getMessage());
                    stopListening();
                }
            };
        }
        if (listen) {
            startListening();
        } else {
            stopListening();
        }
    }
}
