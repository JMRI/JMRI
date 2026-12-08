package jmri.jmrit.symbolicprog;

import java.util.HashMap;

import jmri.progdebugger.ProgDebugger;
import jmri.util.JUnitUtil;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class SpeedTableVarValueTest {

    @Test
    public void testCTor() {
        SpeedTableVarValue t = new SpeedTableVarValue();
        Assert.assertNotNull("exists",t);
    }

    private static final int FIRST_CV = 67;
    private static final int ENTRIES = 28;

    private HashMap<String, CvValue> cvMap;

    private SpeedTableVarValue makeSpeedTable() {
        ProgDebugger p = new ProgDebugger();
        cvMap = new HashMap<>();
        for (int i = 0; i < ENTRIES; i++) {
            String n = Integer.toString(FIRST_CV + i);
            cvMap.put(n, new CvValue(n, p));
        }
        return new SpeedTableVarValue("Speed Table", "", "", false, false, false, false,
                Integer.toString(FIRST_CV), "VVVVVVVV", 0, 255, cvMap, null, null, ENTRIES, false);
    }

    @Test
    public void testDisposeDisconnectsEveryRepresentation() {
        SpeedTableVarValue t = makeSpeedTable();
        Assertions.assertNotNull(t.getNewRep(""));
        Assertions.assertNotNull(t.getNewRep(""));

        t.dispose();

        for (CvValue cv : cvMap.values()) {
            Assertions.assertEquals(0, cv.prop.getPropertyChangeListeners().length,
                    "listeners left on CV " + cv.number());
        }
    }

    @Test
    public void testErrorTimeoutAfterTheModelsAreDisposed() {
        SpeedTableVarValue t = makeSpeedTable();
        Assertions.assertNotNull(t.getNewRep(""));
        CvValue cv = cvMap.get(Integer.toString(FIRST_CV + 5));

        // as a programmer window closes: the variables are disposed, then the CV model empties the shared map,
        // while a CV's error timer may still be running
        t.dispose();
        cvMap.clear();

        Assertions.assertDoesNotThrow(cv::errorTimeout);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(SpeedTableVarValueTest.class);

}
