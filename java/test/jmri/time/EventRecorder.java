package jmri.time;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Records the names of the events a listener gets, for the clock tests.
 * Some clock events come from a timer thread, so the list is synchronized.
 */
public class EventRecorder implements PropertyChangeListener {

    public final List<String> names = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void propertyChange(PropertyChangeEvent evt) {
        names.add(evt.getPropertyName());
    }

}
