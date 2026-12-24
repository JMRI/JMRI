package jmri.jmrit.throttle;

import java.awt.Container;
import java.awt.Component;
import java.awt.Rectangle;

import javax.swing.JDesktopPane;
import javax.swing.JFrame;
import javax.swing.JPanel;

import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.DccThrottle;
import jmri.InstanceManager;
import jmri.LocoAddress;
import jmri.SpeedStepMode;
import jmri.ThrottleListener;
import jmri.jmrit.throttle.preferences.ThrottlesPreferences;
import jmri.jmrit.throttle.panels.ControlPanel;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Test simple functioning of ControlPanel
 *
 * @author Paul Bender Copyright (C) 2016
 */
@jmri.util.junit.annotations.DisabledIfHeadless
public class ControlPanelTest {

    private ControlPanel panel;
    private JFrame frame;
    private DccThrottle throttle;

    private void setupControlPanel() {
        panel = new ControlPanel();
        assertNotNull( panel, "exists");

        frame = new JFrame("ControlPanelTest");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setVisible(true);
        frame.setSize(200, 400);

        JPanel mainPanel = new JPanel();
        mainPanel.setOpaque(true);
        mainPanel.add(new JDesktopPane());
        mainPanel.add(panel);
        
        panel.setVisible(true);

        frame.add(mainPanel);
    }

    private void checkFrameOverlap(Container f) {
        synchronized(f.getTreeLock()) {
            int count = f.getComponentCount();
            for (int i1 =0 ; i1 < count; i1++) {
                Component c1 = f.getComponent(i1);
                for (int i2 = i1+1; i2 < count; i2++ ) {
                    Component c2 = f.getComponent(i2);
                    if (c1 == c2) {
                        continue;
                    }
                    if (!c1.isVisible()) {
                        continue;
                    }
                    if (!c2.isVisible()) {
                        continue;
                    }
                    Rectangle r1 = c1.getBounds();
                    Rectangle r2 = c2.getBounds();
                    assertFalse(r1.intersects(r2),
                        () -> String.format("Components %s(%s) and %s(%s) overlap%n",
                            c1.getName(), c1.getClass().getName(),
                            c2.getName(), c2.getClass().getName()));
                }

                if (c1 instanceof Container) {
                    checkFrameOverlap((Container)c1);
                }
            }
        }
    }

    @Test
    public void testCtor() {
        setupControlPanel();

        checkFrameOverlap(panel);
        assertNotNull(panel.getSpeedSlider());

    }

    @Test
    public void testExtendedThrottle() {

        InstanceManager.getDefault(ThrottlesPreferences.class).setUsingFunctionIcon(false);
        setupControlPanel();

        checkFrameOverlap(panel);

        panel.setSpeedController(ControlPanel.STEPDISPLAY);
        checkFrameOverlap(panel);

        panel.setSpeedController(ControlPanel.SLIDERDISPLAY);
        checkFrameOverlap(panel);

        panel.setSpeedController(ControlPanel.SLIDERDISPLAYCONTINUOUS);
        checkFrameOverlap(panel);
    }

    @Test
    public void testIconThrottle() {

        InstanceManager.throttleManagerInstance().supportedSpeedModes();
        InstanceManager.getDefault(ThrottlesPreferences.class).setUsingFunctionIcon(true);
        setupControlPanel();

        checkFrameOverlap(panel);

        panel.setSpeedController(ControlPanel.STEPDISPLAY);
        checkFrameOverlap(panel);

        panel.setSpeedController(ControlPanel.SLIDERDISPLAY);
        checkFrameOverlap(panel);

        panel.setSpeedController(ControlPanel.SLIDERDISPLAYCONTINUOUS);
        checkFrameOverlap(panel);
    }

    @ParameterizedTest
    @EnumSource(SpeedStepMode.class)
    public void testSpeedStepModes(SpeedStepMode mode) {

        InstanceManager.getDefault(ThrottlesPreferences.class).setUsingFunctionIcon(true);
        setupControlPanel();

        InstanceManager.throttleManagerInstance().requestThrottle(3,
            new ThrottleListener(){
              @Override
              public void notifyThrottleFound(DccThrottle t) {
                throttle = t;
                throttle.setSpeedStepMode(mode);
                panel.notifyAddressThrottleFound(t);
              }

              @Override
              public void notifyFailedThrottleRequest(LocoAddress address,
                  String reason) {
              }
              @Override
              public void notifyDecisionRequired(LocoAddress address,
                  DecisionType question) {
              }
            });

        assertNotNull(throttle);
        assertEquals( 0.0, throttle.getSpeedSetting(), 1e-7);
        assertEquals(mode, throttle.getSpeedStepMode());

    }

    /**
     * A throttle changed on another thread, as by a Warrant or a script, is
     * shown by the panel on the GUI thread, not on the thread that changed it.
     *
     * @throws InterruptedException if interrupted while holding the GUI thread
     */
    @Test
    public void testThrottleChangeOnOtherThreadShownOnGuiThread() throws InterruptedException {
        setupControlPanel();
        InstanceManager.throttleManagerInstance().requestThrottle(3,
            new ThrottleListener(){
              @Override
              public void notifyThrottleFound(DccThrottle t) {
                throttle = t;
                panel.notifyAddressThrottleFound(t);
              }

              @Override
              public void notifyFailedThrottleRequest(LocoAddress address,
                  String reason) {
              }
              @Override
              public void notifyDecisionRequired(LocoAddress address,
                  DecisionType question) {
              }
            });
        assertNotNull(throttle);
        int before = ThreadingUtil.runOnGUIwithReturn(() -> panel.getSpeedSlider().getValue());

        int whileHeld;
        try (GuiThreadHold hold = new GuiThreadHold()) {
            throttle.setSpeedSetting(0.5f); // on this thread, not the GUI thread
            whileHeld = panel.getSpeedSlider().getValue();
        }

        assertEquals(before, whileHeld, "slider not changed off the GUI thread");
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(() -> panel.getSpeedSlider().getValue() != before),
            "slider follows the throttle");
    }

    private void getThrottle() {
        InstanceManager.throttleManagerInstance().requestThrottle(3,
            new ThrottleListener(){
              @Override
              public void notifyThrottleFound(DccThrottle t) {
                throttle = t;
                panel.notifyAddressThrottleFound(t);
              }

              @Override
              public void notifyFailedThrottleRequest(LocoAddress address,
                  String reason) {
              }
              @Override
              public void notifyDecisionRequired(LocoAddress address,
                  DecisionType question) {
              }
            });
        assertNotNull(throttle);
    }

    @Test
    public void testNoMomentumByDefault() {
        setupControlPanel();
        getThrottle();
        assertEquals(0.0f, panel.getMomentumAccel());
        ThreadingUtil.runOnGUI(() -> panel.getSpeedSlider().setValue(panel.getSpeedSlider().getMaximum() / 2));
        assertEquals(0.5f, throttle.getSpeedSetting(), 0.02f, "the speed set is sent at once");
        org.jdom2.Element xml = panel.getXml();
        assertNull(xml.getAttribute("momentumAccel"), "nothing saved when not used");
    }

    @Test
    public void testMomentumReachesTheSpeedGradually() {
        setupControlPanel();
        getThrottle();
        panel.setMomentum(1.0f, 2.0f); // 1 s to full speed, 2 s to stop
        long start = System.currentTimeMillis();
        ThreadingUtil.runOnGUI(() -> panel.getSpeedSlider().setValue(panel.getSpeedSlider().getMaximum() / 2));
        float first = ThreadingUtil.runOnGUIwithReturn(() -> throttle.getSpeedSetting());
        assertTrue(first > 0.0f && first < 0.2f, "first step only: " + first);
        assertEquals(panel.getSpeedSlider().getMaximum() / 2,
            (int) ThreadingUtil.runOnGUIwithReturn(() -> panel.getSpeedSlider().getValue()), "slider stays at the speed set");
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(() -> throttle.getSpeedSetting()) >= 0.49f, "reaches half speed");
        long took = System.currentTimeMillis() - start;
        assertTrue(took >= 350, "about half a second to half speed: " + took + " ms");
        // stopping by the slider takes the slower rate
        ThreadingUtil.runOnGUI(() -> panel.getSpeedSlider().setValue(0));
        JUnitUtil.waitFor(300);
        assertTrue(ThreadingUtil.runOnGUIwithReturn(() -> throttle.getSpeedSetting()) > 0.2f, "still slowing");
        JUnitUtil.waitFor(() -> ThreadingUtil.runOnGUIwithReturn(() -> throttle.getSpeedSetting()) == 0.0f, "stops");
    }

    @Test
    public void testEmergencyStopIsAtOnce() {
        setupControlPanel();
        getThrottle();
        panel.setMomentum(5.0f, 5.0f);
        ThreadingUtil.runOnGUI(() -> panel.getSpeedSlider().setValue(panel.getSpeedSlider().getMaximum()));
        JUnitUtil.waitFor(300);
        ThreadingUtil.runOnGUI(() -> panel.stop());
        assertEquals(-1.0f, ThreadingUtil.runOnGUIwithReturn(() -> throttle.getSpeedSetting()), "emergency stop");
        JUnitUtil.waitFor(300);
        assertTrue(ThreadingUtil.runOnGUIwithReturn(() -> throttle.getSpeedSetting()) <= 0.0f, "and stays stopped");
    }

    @Test
    public void testSpeedSetElsewhereWins() {
        setupControlPanel();
        getThrottle();
        panel.setMomentum(5.0f, 5.0f);
        ThreadingUtil.runOnGUI(() -> panel.getSpeedSlider().setValue(panel.getSpeedSlider().getMaximum()));
        JUnitUtil.waitFor(300);
        ThreadingUtil.runOnGUI(() -> throttle.setSpeedSetting(-1.0f)); // another throttle's emergency stop
        JUnitUtil.waitFor(300);
        assertTrue(ThreadingUtil.runOnGUIwithReturn(() -> throttle.getSpeedSetting()) <= 0.0f, "momentum gives way");
        assertEquals(0, (int) ThreadingUtil.runOnGUIwithReturn(() -> panel.getSpeedSlider().getValue()), "slider shows it");
    }

    @Test
    public void testASpeedLimitIsShownWithItsReason() {
        setupControlPanel();
        getThrottle();
        assertEquals("", ThreadingUtil.runOnGUIwithReturn(() -> panel.getLimitText()), "not limited, nothing shown");
        jmri.jmrix.ThrottleSpeedLimits limits = InstanceManager.getDefault(jmri.jmrix.ThrottleSpeedLimits.class);
        Object holder = new Object();
        limits.setLimit(holder, throttle.getLocoAddress(), 0.0f, "B-12 is held by Up Freight");
        JUnitUtil.waitFor(() -> "Held at stop: B-12 is held by Up Freight".equals(
                ThreadingUtil.runOnGUIwithReturn(() -> panel.getLimitText())), "the stop and why shown");
        limits.setLimit(holder, throttle.getLocoAddress(), 0.25f, "a caution");
        JUnitUtil.waitFor(() -> "Limited to 25%: a caution".equals(
                ThreadingUtil.runOnGUIwithReturn(() -> panel.getLimitText())), "a lower speed and why shown");
        limits.setLimit(new Object(), new jmri.DccLocoAddress(99, false), 0.0f, "another loco");
        JUnitUtil.waitFor(100);
        assertEquals("Limited to 25%: a caution", ThreadingUtil.runOnGUIwithReturn(() -> panel.getLimitText()),
                "another loco's limit is not shown");
        limits.clearLimit(holder, throttle.getLocoAddress());
        JUnitUtil.waitFor(() -> "".equals(ThreadingUtil.runOnGUIwithReturn(() -> panel.getLimitText())),
                "hidden once lifted");
    }

    @Test
    public void testALimitForOneDirectionIsShownGoingThatWay() {
        setupControlPanel();
        getThrottle();
        throttle.setIsForward(true);
        jmri.jmrix.ThrottleSpeedLimits limits = InstanceManager.getDefault(jmri.jmrix.ThrottleSpeedLimits.class);
        limits.setLimit(this, throttle.getLocoAddress(), 0.0f, "B-12 is held by Up Freight", true);
        JUnitUtil.waitFor(() -> "Held at stop: B-12 is held by Up Freight".equals(
                ThreadingUtil.runOnGUIwithReturn(() -> panel.getLimitText())), "shown going forward");
        throttle.setIsForward(false);
        JUnitUtil.waitFor(() -> "".equals(ThreadingUtil.runOnGUIwithReturn(() -> panel.getLimitText())),
                "not shown in reverse, which it isn't held back from");
        throttle.setIsForward(true);
        JUnitUtil.waitFor(() -> !"".equals(ThreadingUtil.runOnGUIwithReturn(() -> panel.getLimitText())),
                "shown again going forward");
        limits.clearLimit(this, throttle.getLocoAddress());
    }

    @Test
    public void testMomentumSavedAndRestored() {
        setupControlPanel();
        panel.setMomentum(3.5f, 7.0f);
        org.jdom2.Element xml = panel.getXml();
        ControlPanel other = new ControlPanel();
        other.setXml(xml);
        assertEquals(3.5f, other.getMomentumAccel());
        assertEquals(7.0f, other.getMomentumDecel());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initDebugThrottleManager();
        InstanceManager.getDefault(ThrottlesPreferences.class).setUseExThrottle(true);
        throttle = null;
    }

    @AfterEach
    public void tearDown() {
        if( frame != null ) {
            JUnitUtil.dispose(frame);
            frame = null;
        }

        JUnitUtil.resetWindows(false,false);
        JUnitUtil.tearDown();
    }
}
