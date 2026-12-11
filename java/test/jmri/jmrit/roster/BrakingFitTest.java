package jmri.jmrit.roster;

import java.util.ArrayList;
import java.util.List;

import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Braking found from the braking test's runs, and kept with the speed profile.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class BrakingFitTest {

    private static final float LENGTH = 300.0f;

    /**
     * The time a loco with this braking takes to cover the length, after
     * being told to stop: the first root of L = v t - a (t - d)^2 / 2 after d.
     */
    private static float time(float v, float a, float d) {
        if (v * d >= LENGTH) {
            return LENGTH / v;
        }
        // with u = t - d: a u^2 / 2 - v u + (L - v d) = 0
        double c = LENGTH - v * d;
        double u = (v - Math.sqrt(v * v - 2.0 * a * c)) / a;
        return (float) (d + u);
    }

    @Test
    public void testDelayAndDecelerationFromRunsAtSeveralSpeeds() {
        List<BrakingFit.Run> runs = new ArrayList<>();
        for (float v : new float[]{250.0f, 350.0f, 450.0f}) {
            runs.add(new BrakingFit.Run(v, LENGTH, time(v, 120.0f, 0.25f)));
        }
        BrakingFit fit = BrakingFit.fit(runs, 0.0f);
        assertNotNull(fit);
        assertTrue(fit.delayFitted, "delay found");
        assertEquals(0.25f, fit.delaySec, 0.002f);
        assertEquals(120.0f, fit.decelerationMms2, 1.0f);
        assertEquals(3, fit.runsUsed);
        assertTrue(fit.rmsErrorMm < 1.0f, "fits, " + fit.rmsErrorMm);
        // 250 mm/s: 62.5 mm before slowing, then 250^2 / 240 = 260.4 mm
        assertEquals(322.9f, fit.stoppingDistanceMm(250.0f), 1.0f);
    }

    @Test
    public void testDecelerationBySpeed() {
        // a decoder that slows harder from higher speeds, with one delay
        List<BrakingFit.Run> runs = new ArrayList<>();
        runs.add(new BrakingFit.Run(250.0f, LENGTH, time(250.0f, 100.0f, 0.2f)));
        runs.add(new BrakingFit.Run(250.0f, LENGTH, time(250.0f, 100.0f, 0.2f)));
        runs.add(new BrakingFit.Run(450.0f, LENGTH, time(450.0f, 200.0f, 0.2f)));
        runs.add(new BrakingFit.Run(450.0f, LENGTH, time(450.0f, 200.0f, 0.2f)));
        BrakingFit fit = BrakingFit.fit(runs, 0.0f);
        assertNotNull(fit);
        assertEquals(2, fit.bySpeed.size(), "one for each speed");
        float slow = fit.bySpeed.get(fit.bySpeed.firstKey());
        float fast = fit.bySpeed.get(fit.bySpeed.lastKey());
        // the one delay found for both takes up some of the difference, so
        // only the order is certain
        assertTrue(fast > slow, "harder from the higher speed: " + slow + ", " + fast);

        RosterEntry re = new RosterEntry();
        re.setId("bySpeed");
        RosterSpeedProfile sp = new RosterSpeedProfile(re);
        sp.setBrakingDeceleration(true, fit.decelerationMms2);
        sp.setBrakingBySpeed(true, java.util.Map.of(250.0f, 100.0f, 450.0f, 200.0f));
        assertEquals(150.0f, sp.getBrakingDeceleration(true, 350.0f), 0.01f, "between them");
        assertEquals(100.0f, sp.getBrakingDeceleration(true, 100.0f), 0.01f, "below the lowest");
        assertEquals(200.0f, sp.getBrakingDeceleration(true, 600.0f), 0.01f, "above the highest");
        assertEquals(0.0f, sp.getBrakingDeceleration(false, 350.0f), 0.01f, "reverse not measured");

        sp.setSpeed(500, 100.0f, 90.0f);
        Element e = new Element("locomotive");
        sp.store(e);
        RosterSpeedProfile loaded = new RosterSpeedProfile(re);
        loaded.load(e.getChild("speedprofile"));
        assertEquals(150.0f, loaded.getBrakingDeceleration(true, 350.0f), 0.01f, "kept with the profile");
    }

    @Test
    public void testOneSpeedHasNoDecelerationBySpeed() {
        List<BrakingFit.Run> runs = new ArrayList<>();
        runs.add(new BrakingFit.Run(250.0f, LENGTH, time(250.0f, 120.0f, 0.25f)));
        BrakingFit fit = BrakingFit.fit(runs, 0.25f);
        assertNotNull(fit);
        assertTrue(fit.bySpeed.isEmpty());
        RosterSpeedProfile sp = new RosterSpeedProfile(new RosterEntry());
        sp.setBrakingDeceleration(true, 120.0f);
        assertEquals(120.0f, sp.getBrakingDeceleration(true, 350.0f), 0.01f, "the single figure");
        Element e = new Element("locomotive");
        sp.setSpeed(500, 100.0f, 90.0f);
        sp.store(e);
        assertNull(e.getChild("speedprofile").getChild("brakingBySpeed"), "stored as before");
    }

    @Test
    public void testOneSpeedUsesTheDelayGiven() {
        List<BrakingFit.Run> runs = new ArrayList<>();
        runs.add(new BrakingFit.Run(250.0f, LENGTH, time(250.0f, 120.0f, 0.25f)));
        runs.add(new BrakingFit.Run(250.0f, LENGTH, time(250.0f, 120.0f, 0.25f)));
        BrakingFit fit = BrakingFit.fit(runs, 0.25f);
        assertNotNull(fit);
        assertFalse(fit.delayFitted, "delay given");
        assertEquals(0.25f, fit.delaySec, 0.0001f);
        assertEquals(120.0f, fit.decelerationMms2, 0.5f);
    }

    @Test
    public void testRunsNotReachingTheEndStillMovingAreNotUsed() {
        List<BrakingFit.Run> runs = new ArrayList<>();
        // as fast or faster than its speed: not slowing, so not usable
        runs.add(new BrakingFit.Run(100.0f, LENGTH, 3.0f));
        runs.add(new BrakingFit.Run(100.0f, LENGTH, 2.0f));
        assertNull(BrakingFit.fit(runs, 0.0f));
        runs.add(new BrakingFit.Run(250.0f, LENGTH, time(250.0f, 80.0f, 0.0f)));
        BrakingFit fit = BrakingFit.fit(runs, 0.0f);
        assertNotNull(fit);
        assertEquals(1, fit.runsUsed);
        assertEquals(80.0f, fit.decelerationMms2, 0.5f);
    }

    @Test
    public void testBrakingKeptWithTheProfileOnlyWhenMeasured() {
        RosterEntry re = new RosterEntry();
        re.setId("braking");
        RosterSpeedProfile sp = new RosterSpeedProfile(re);
        sp.setSpeed(500, 100.0f, 90.0f);
        Element e = new Element("locomotive");
        sp.store(e);
        assertNull(e.getChild("speedprofile").getChild("braking"), "stored as before");

        sp.setBrakingDeceleration(true, 120.0f);
        sp.setBrakingDeceleration(false, 110.5f);
        e = new Element("locomotive");
        sp.store(e);
        assertNotNull(e.getChild("speedprofile").getChild("braking"));

        RosterSpeedProfile loaded = new RosterSpeedProfile(re);
        loaded.load(e.getChild("speedprofile"));
        assertEquals(120.0f, loaded.getBrakingDeceleration(true), 0.0001f);
        assertEquals(110.5f, loaded.getBrakingDeceleration(false), 0.0001f);
        assertEquals(0.0f, new RosterSpeedProfile(re).getBrakingDeceleration(true), 0.0001f, "not measured");
        sp.setBrakingDeceleration(true, -5.0f);
        assertEquals(0.0f, sp.getBrakingDeceleration(true), 0.0001f, "not a deceleration");
    }

    @Test
    public void testDecoderStopDistanceKeptOnlyWhenSet() {
        RosterEntry re = new RosterEntry();
        re.setId("decoderStop");
        RosterSpeedProfile sp = new RosterSpeedProfile(re);
        sp.setSpeed(500, 100.0f, 90.0f);
        Element e = new Element("locomotive");
        sp.store(e);
        assertNull(e.getChild("speedprofile").getChild("decoderStopDistance"), "stored as before");
        sp.setDecoderStopDistance(true, 250.0f);
        sp.setDecoderStopDistance(false, 240.0f);
        e = new Element("locomotive");
        sp.store(e);
        RosterSpeedProfile loaded = new RosterSpeedProfile(re);
        loaded.load(e.getChild("speedprofile"));
        assertEquals(250.0f, loaded.getDecoderStopDistance(true), 0.0001f);
        assertEquals(240.0f, loaded.getDecoderStopDistance(false), 0.0001f);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
