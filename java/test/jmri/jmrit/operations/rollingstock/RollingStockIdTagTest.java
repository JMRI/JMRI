package jmri.jmrit.operations.rollingstock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jmri.IdTag;
import jmri.IdTagManager;
import jmri.InstanceManager;
import jmri.Reporter;
import jmri.ReporterManager;
import jmri.jmrit.operations.OperationsTestCase;
import jmri.jmrit.operations.rollingstock.cars.Car;
import jmri.util.JUnitUtil;

/**
 * Tests rolling stock following its RFID IdTag.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class RollingStockIdTagTest extends OperationsTestCase {

    private Car car;
    private IdTag tag;
    private Reporter reader;

    @BeforeEach
    @Override
    public void setUp() {
        super.setUp();
        JUnitUtil.initReporterManager();
        reader = InstanceManager.getDefault(ReporterManager.class).provideReporter("IR1");
        tag = InstanceManager.getDefault(IdTagManager.class).provideIdTag("ID1234");
        car = new Car("CP", "1234");
        car.setIdTag(tag);
    }

    @Test
    public void testTagSeenSetsWhenLastSeenAndLastMoveDate() {
        List<Object> seen = new ArrayList<>();
        car.addPropertyChangeListener(e -> {
            if (e.getPropertyName().equals("rolling stock whenLastSeen")) {
                seen.add(e.getNewValue());
            }
        });

        // a reader seeing the tag reports the time as a java.util.Date
        tag.setWhereLastSeen(reader);

        LocalDateTime whenLastSeen = car.getWhenLastSeen();
        assertNotNull(whenLastSeen, "car has the time its tag was seen");
        assertEquals(whenLastSeen, car.getLastMoveDate(), "last move date is the time the tag was seen");
        assertEquals(List.of(whenLastSeen), seen, "car tells its listeners when its tag was seen");
    }

}
