package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.io.File;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import jmri.TrainRecord;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A train's information, saved and read again. Every field TrainInfo has a
 * setter and a getter for is looked at, so one that is added and isn't saved
 * fails here.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainInfoComesBackTest {

    /**
     * The file's own version, a choice the New Train window doesn't offer, and
     * the older setters of where trains are chosen from (see setTrainsFrom).
     */
    private static final Set<String> NOT_LOOKED_AT = Set.of("setVersion", "setDynamicTransitCloseLoopIfPossible",
            "setTrainFromRoster", "setTrainFromTrains", "setTrainFromUser", "setTrainFromSetLater");

    @TempDir
    File folder;

    /**
     * @param delay  the kind of delay at the start and of each restart
     * @param unused the fields that belong to the other kind, and aren't saved
     */
    @ParameterizedTest
    @CsvSource({ActiveTrain.TIMEDDELAY + ",set(DelaySensorName|.*Reset(Start|Restart)Sensor|.*RestartSensorName)",
        ActiveTrain.SENSORDELAY + ",set(DepartureTime(Hr|Min)|.*RestartDelayMin)"})
    public void testEveryFieldComesBack(int delay, String unused) throws Exception {
        TrainInfo info = new TrainInfo();
        Map<String, Object> defaults = read(info);
        for (Map.Entry<String, Object> e : defaults.entrySet()) {
            setter(e.getKey()).invoke(info, other(e.getKey(), e.getValue(), delay));
        }
        Map<String, Object> saved = read(info);
        for (Map.Entry<String, Object> e : saved.entrySet()) {
            assertNotEquals(defaults.get(e.getKey()), e.getValue(), e.getKey() + " is away from its default");
        }
        Map<String, Object> read = read(saveAndRead(info));
        saved.keySet().removeIf(name -> name.matches(unused));
        read.keySet().removeIf(name -> name.matches(unused));
        assertEquals(text(saved), text(read));
    }

    @Test
    public void testANewTrainsFieldsComeBackAsTheyWere() throws Exception {
        TrainInfo info = new TrainInfo();
        assertEquals(text(read(info)), text(read(saveAndRead(info))));
    }

    private TrainInfo saveAndRead(TrainInfo info) throws Exception {
        TrainInfoFile file = new TrainInfoFile();
        file.setFileLocation(folder.getPath() + File.separator);
        file.writeTrainInfo(info, "train.xml");
        return file.readTrainInfo("train.xml");
    }

    private static Object other(String name, Object value, int delay) {
        switch (name) {
            case "setDelayedStart":
            case "setDelayedRestart":
            case "setReverseDelayedRestart":
                return delay;
            case "setAllocationMethod":
                return ActiveTrain.ALLOCATE_BY_SAFE_SECTIONS;
            case "setDriverPowerPercent":
            case "setStopBySpeedProfileAdjust":
                return 0.55f; // at most 1
            case "setTrainType":
                return Bundle.getMessage("LOCAL_FREIGHT");
            case "setRampRate":
                return Bundle.getMessage("RAMP_SPEEDPROFILE");
            case "setFunctionsOffAtStart":
                return "1,3";
            case "setDetectionMarkers":
                return List.of(TrainRecord.DetectionMarker.front(220.0),
                        TrainRecord.DetectionMarker.atOffset(600.0, 250.0));
            default:
        }
        if (value instanceof Boolean) {
            return !(Boolean) value;
        } else if (value instanceof Integer) {
            return (Integer) value + 7;
        } else if (value instanceof Float) {
            return (Float) value + 0.25f;
        } else if (value instanceof Enum) {
            Object[] all = value.getClass().getEnumConstants();
            return all[(((Enum<?>) value).ordinal() + 1) % all.length];
        }
        return "x" + name.substring(3);
    }

    /** @return each field's value, by the name of its setter */
    private static Map<String, Object> read(TrainInfo info) throws ReflectiveOperationException {
        Map<String, Object> fields = new TreeMap<>();
        for (Method m : TrainInfo.class.getDeclaredMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1 && !NOT_LOOKED_AT.contains(m.getName())) {
                Method getter = getter(m);
                if (getter != null) {
                    fields.put(m.getName(), getter.invoke(info));
                }
            }
        }
        return fields;
    }

    private static String text(Map<String, Object> fields) {
        return fields.toString().replace(", ", "\n");
    }

    private static Method setter(String name) {
        for (Method m : TrainInfo.class.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == 1 && getter(m) != null) {
                return m;
            }
        }
        throw new IllegalArgumentException(name);
    }

    private static Method getter(Method setter) {
        for (String start : new String[]{"get", "is"}) {
            try {
                Method m = TrainInfo.class.getDeclaredMethod(start + setter.getName().substring(3));
                if (m.getReturnType() == setter.getParameterTypes()[0]) {
                    return m;
                }
            } catch (NoSuchMethodException e) {
                // the other name, or not a field
            }
        }
        return null;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
