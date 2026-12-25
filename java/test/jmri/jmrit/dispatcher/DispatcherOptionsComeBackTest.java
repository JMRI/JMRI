package jmri.jmrit.dispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;

import jmri.InstanceManager;
import jmri.ScaleManager;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.jdom2.JDOMException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JDialogOperator;

/**
 * Dispatcher's options, saved and read again. Every option DispatcherFrame
 * has a setter and a getter for is looked at, so one that is added and isn't
 * saved fails here.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class DispatcherOptionsComeBackTest {

    /** Not options: what Dispatcher is doing, and the panel, which is saved by name. */
    private static final Set<String> NOT_OPTIONS = Set.of("setNewTrainActive", "setLayoutEditor");

    private File file;
    private DispatcherFrame dispatcher;
    private LayoutEditor panel; // Auto Allocate can't be on without one

    @Test
    public void testEveryOptionComesBack() throws Exception {
        Map<String, Object> defaults = read();
        change(defaults, true);
        Map<String, Object> saved = read();
        for (Map.Entry<String, Object> e : saved.entrySet()) {
            assertNotEquals(defaults.get(e.getKey()), e.getValue(), e.getKey() + " is away from its default");
        }
        saveThenRead(defaults);
        assertEquals(text(saved), text(read()));
    }

    /**
     * A number that belongs to an option that is off is still there when the
     * option is turned on in a later session.
     */
    @Test
    public void testNumbersComeBackWithEveryBoxAsItWas() throws Exception {
        Map<String, Object> defaults = read();
        change(defaults, false);
        Map<String, Object> saved = read();
        saveThenRead(defaults);
        assertEquals(text(saved), text(read()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"minthrottleinterval", "fullramptime", "powerresumedelay", "stopresponsetime"})
    public void testANumberThatCantBeReadIsLeftAsItWas(String name) throws Exception {
        Map<String, Object> defaults = read();
        InstanceManager.getDefault(OptionsFile.class).writeDispatcherOptions(dispatcher);
        String options = Files.readString(file.toPath());
        String odd = options.replaceFirst(name + "=\"\\d+\"", name + "=\"soon\"");
        assertNotEquals(options, odd, name + " is saved");
        Files.writeString(file.toPath(), odd);
        InstanceManager.getDefault(OptionsFile.class).readDispatcherOptions(dispatcher);
        assertEquals(text(defaults), text(read()), "all the options are read");
        assertNotNull(JUnitAppender.checkForMessageStartingWith("Dispatcher options: "), "with a warning");
    }

    /** The folder the options are kept in isn't there until something is saved in it. */
    @Test
    public void testOptionsAreSavedInANewProfile(@TempDir File profile) throws Exception {
        File inFolder = new File(new File(profile, "dispatcher"), "dispatcheroptions.xml");
        OptionsFile.setDefaultFileName(inFolder.getPath());
        InstanceManager.getDefault(OptionsFile.class).writeDispatcherOptions(dispatcher);
        assertTrue(inFolder.isFile());
    }

    /**
     * Auto Release needs a panel too. A Section may change while the message
     * about it waits, and after.
     */
    @Test
    public void testAutoReleaseWithNoPanel() {
        JUnitUtil.dispose(dispatcher);
        JUnitUtil.dispose(panel);
        InstanceManager.reset(DispatcherFrame.class);
        dispatcher = InstanceManager.getDefault(DispatcherFrame.class);
        Thread answer = new Thread(() -> {
            JDialogOperator message = new JDialogOperator(Bundle.getMessage("MessageTitle"));
            ThreadingUtil.runOnGUI(dispatcher::sectionOccupancyChanged);
            new JButtonOperator(message, "OK").push();
        }, "answers the message");
        answer.start();
        ThreadingUtil.runOnGUI(() -> dispatcher.setAutoRelease(true));
        JUnitUtil.waitThreadTerminated(answer);
        assertFalse(dispatcher.getAutoRelease(), "turned off, as there is no panel");
        ThreadingUtil.runOnGUI(dispatcher::sectionOccupancyChanged); // an exception there is logged, and fails the test
    }

    /**
     * The fast clock runs on while the message that Auto Allocate needs a
     * panel waits to be answered, and each minute asks for a scan.
     */
    @Test
    public void testAutoAllocateWithNoPanelWhileItsMessageWaits() {
        JUnitUtil.dispose(dispatcher);
        JUnitUtil.dispose(panel);
        InstanceManager.reset(DispatcherFrame.class);
        dispatcher = InstanceManager.getDefault(DispatcherFrame.class);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread answer = new Thread(() -> {
            JDialogOperator message = new JDialogOperator(Bundle.getMessage("MessageTitle"));
            try {
                ThreadingUtil.runOnGUI(dispatcher::queueScanOfAllocationRequests);
            } catch (RuntimeException e) {
                thrown.set(e);
            }
            new JButtonOperator(message, "OK").push();
        }, "answers the message");
        answer.start();
        ThreadingUtil.runOnGUI(() -> dispatcher.setAutoAllocate(true));
        JUnitUtil.waitThreadTerminated(answer);
        assertNull(thrown.get());
        assertFalse(dispatcher.getAutoAllocate(), "turned off, as there is no panel");
    }

    /** Save the options, put every one back to its default, and read the file. */
    private void saveThenRead(Map<String, Object> defaults) throws IOException, JDOMException,
            ReflectiveOperationException {
        OptionsFile options = InstanceManager.getDefault(OptionsFile.class);
        options.writeDispatcherOptions(dispatcher);
        for (Map.Entry<String, Object> e : defaults.entrySet()) {
            setter(e.getKey()).invoke(dispatcher, e.getValue());
        }
        options.readDispatcherOptions(dispatcher);
    }

    private void change(Map<String, Object> defaults, boolean boxesToo) throws ReflectiveOperationException {
        for (Map.Entry<String, Object> e : defaults.entrySet()) {
            Object value = e.getValue();
            if (value instanceof Boolean) {
                value = boxesToo ? !(Boolean) value : value;
            } else if (e.getKey().equals("setSignalType")) {
                value = DispatcherFrame.SECTIONSALLOCATED;
            } else if (value instanceof Integer) {
                value = (Integer) value + 7;
            } else if (e.getKey().equals("setStoppingSpeedName")) {
                value = "Slow";
            } else if (e.getKey().equals("setScale")) {
                value = ScaleManager.getScale("N");
            } else if (value instanceof Enum) {
                Object[] all = value.getClass().getEnumConstants();
                value = all[(((Enum<?>) value).ordinal() + 1) % all.length];
            }
            setter(e.getKey()).invoke(dispatcher, value);
        }
    }

    /** @return each option's value, by the name of its setter */
    private Map<String, Object> read() throws ReflectiveOperationException {
        Map<String, Object> options = new TreeMap<>();
        for (Method m : DispatcherFrame.class.getDeclaredMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1 && !NOT_OPTIONS.contains(m.getName())) {
                Method getter = getter(m);
                if (getter != null) {
                    options.put(m.getName(), getter.invoke(dispatcher));
                }
            }
        }
        return options;
    }

    private static String text(Map<String, Object> options) {
        return options.toString().replace(", ", "\n");
    }

    private static Method setter(String name) {
        for (Method m : DispatcherFrame.class.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == 1 && getter(m) != null) {
                return m;
            }
        }
        throw new IllegalArgumentException(name);
    }

    private static Method getter(Method setter) {
        for (String start : new String[]{"get", "is"}) {
            try {
                Method m = DispatcherFrame.class.getDeclaredMethod(start + setter.getName().substring(3));
                if (m.getReturnType() == setter.getParameterTypes()[0]) {
                    return m;
                }
            } catch (NoSuchMethodException e) {
                // the other name, or not an option
            }
        }
        return null;
    }

    @BeforeEach
    public void setUp(@TempDir File folder) {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        file = new File(folder, "dispatcheroptions.xml");
        OptionsFile.setDefaultFileName(file.getPath());
        panel = new LayoutEditor("Panel");
        dispatcher = InstanceManager.getDefault(DispatcherFrame.class);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.dispose(dispatcher);
        JUnitUtil.dispose(panel);
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        JUnitUtil.clearShutDownManager();
        JUnitUtil.resetWindows(false, false);
        JUnitUtil.tearDown();
    }
}
