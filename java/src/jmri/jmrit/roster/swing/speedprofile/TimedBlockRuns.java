package jmri.jmrit.roster.swing.speedprofile;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.function.LongSupplier;
import java.util.function.ToDoubleFunction;

import javax.annotation.Nonnull;
import javax.swing.Timer;

import jmri.DccThrottle;
import jmri.Sensor;
import jmri.util.ThreadingUtil;

/**
 * Measures a loco's speed over the timed Block of the speed profile tool, from
 * its start, Block and finish sensors.
 * <p>
 * The loco starts in the start Block, facing the timed one. A forward run ends
 * in the finish Block and a run in reverse in the start Block, so where the
 * next run is the same way as the last the loco is first taken back across,
 * untimed. It is timed from the Block sensor going active to the sensor beyond
 * doing so. After that it is moved clear of the timed Block, and on for long
 * enough to be up to speed when it comes back.
 * <p>
 * A loco that doesn't reach a sensor in time is taken back to where it
 * started, and the run gives a speed of 0. One that gets past a sensor that
 * didn't see it is stopped, and the run fails.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
class TimedBlockRuns implements SpeedRuns {

    private enum Phase {
        IDLE, CROSSING_BACK, TO_BLOCK, IN_BLOCK, CLEARING, RUNNING_ON, RECOVERING, STOPPING
    }

    private final DccThrottle throttle;
    private final Sensor startSensor;
    private final Sensor blockSensor;
    private final Sensor finishSensor;
    private final double lengthMm;
    private final double delaySeconds;
    private final float moveSetting;
    private final ToDoubleFunction<Sensor> spreadSeconds;
    private final LongSupplier clock;

    /** How long the loco runs on once clear of the timed Block. */
    int runOnMs = 2500;
    /** How long it is given to stop. */
    int stopMs = 1000;
    /** How long moving it may take, to reach or clear a sensor. */
    int moveTimeoutMs = 120000;
    /** How long the timed Block may read clear before the sensor beyond is active: longer than a brief drop-out. */
    int dropOutMs = 2000;

    private Phase phase = Phase.IDLE;
    private boolean atStart = true;
    private boolean forward;          // the way the run is
    private boolean moving;           // the way the loco is going now
    private float setting;
    private int timeoutMs;
    private Listener listener;
    private long enteredNanos;
    private double speed;
    private double uncertainty;
    private Timer timer;
    private Timer dropOutTimer;       // runs while the timed Block reads clear with the loco in it
    private Runnable ranOn;

    private final PropertyChangeListener sensorListener = this::sensorChanged;

    /**
     * @param throttle      the loco's throttle
     * @param startSensor   the sensor of the start Block, where the loco is
     * @param blockSensor   the sensor of the timed Block
     * @param finishSensor  the sensor of the finish Block
     * @param lengthMm      the length of the timed Block, mm
     * @param delaySeconds  taken off each time, for sensors that differ
     * @param moveSetting   the throttle setting to move the loco at untimed
     * @param spreadSeconds how much a sensor's own delay varies, in seconds
     * @param clock         the time now, ns
     */
    TimedBlockRuns(@Nonnull DccThrottle throttle, @Nonnull Sensor startSensor, @Nonnull Sensor blockSensor,
            @Nonnull Sensor finishSensor, double lengthMm, double delaySeconds, float moveSetting,
            @Nonnull ToDoubleFunction<Sensor> spreadSeconds, @Nonnull LongSupplier clock) {
        this.throttle = throttle;
        this.startSensor = startSensor;
        this.blockSensor = blockSensor;
        this.finishSensor = finishSensor;
        this.lengthMm = lengthMm;
        this.delaySeconds = delaySeconds;
        this.moveSetting = moveSetting;
        this.spreadSeconds = spreadSeconds;
        this.clock = clock;
        for (Sensor s : new Sensor[]{startSensor, blockSensor, finishSensor}) {
            s.addPropertyChangeListener(sensorListener);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void run(float setting, boolean forward, double timeoutSeconds, @Nonnull Listener listener) {
        this.setting = setting;
        this.forward = forward;
        this.listener = listener;
        timeoutMs = (int) Math.min(Integer.MAX_VALUE, timeoutSeconds * 1000);
        speed = 0;
        uncertainty = 0;
        if (blockSensor.getKnownState() == Sensor.ACTIVE) {
            fail(Bundle.getMessage("MatchBlockOccupied", blockSensor.getDisplayName()));
        } else if (atStart != forward) {
            move(Phase.CROSSING_BACK, !forward);
        } else {
            startRun();
        }
    }

    private void startRun() {
        Sensor end = endSensor(forward);
        if (end.getKnownState() == Sensor.ACTIVE) {
            fail(Bundle.getMessage("MatchBlockOccupied", end.getDisplayName()));
            return;
        }
        phase = Phase.TO_BLOCK;
        go(forward, setting);
        startTimer(timeoutMs, this::tooSlow);
    }

    /** Move the loco at the speed for moving it, until it is in the Block at the end that way. */
    private void move(Phase why, boolean way) {
        phase = why;
        go(way, moveSetting);
        startTimer(moveTimeoutMs, () -> fail(Bundle.getMessage("MatchNotMoved", endSensor(way).getDisplayName())));
    }

    private void go(boolean way, float at) {
        moving = way;
        throttle.setIsForward(way);
        throttle.setSpeedSetting(at);
    }

    private Sensor endSensor(boolean way) {
        return way ? finishSensor : startSensor;
    }

    private void sensorChanged(PropertyChangeEvent e) {
        if (Sensor.PROPERTY_KNOWN_STATE.equals(e.getPropertyName())) {
            long nanos = clock.getAsLong(); // before waiting for the layout thread (Swing thread)
            boolean active = Integer.valueOf(Sensor.ACTIVE).equals(e.getNewValue());
            ThreadingUtil.runOnLayoutEventually(() -> changed((Sensor) e.getSource(), active, nanos));
        }
    }

    private void changed(Sensor sensor, boolean active, long nanos) {
        switch (phase) {
            case TO_BLOCK:
                if (sensor == blockSensor && active) {
                    enteredNanos = nanos;
                    phase = Phase.IN_BLOCK;
                    startTimer(timeoutMs, this::tooSlow);
                } else if (sensor == endSensor(forward) && active) {
                    fail(Bundle.getMessage("MatchBlockNotSeen", blockSensor.getDisplayName(), sensor.getDisplayName()));
                }
                break;
            case IN_BLOCK:
                if (sensor == endSensor(forward) && active) {
                    measure(nanos);
                    phase = Phase.CLEARING;
                    go(forward, moveSetting);
                    startTimer(moveTimeoutMs, () -> fail(Bundle.getMessage("MatchNotCleared", blockSensor.getDisplayName())));
                    clearIfOut();
                } else if (sensor == blockSensor) {
                    checkDropOut(active);
                }
                break;
            case CROSSING_BACK:
            case RECOVERING:
                if (sensor == blockSensor) {
                    checkDropOut(active);
                }
                clearIfOut();
                break;
            case CLEARING:
                clearIfOut();
                break;
            case RUNNING_ON:
                if (sensor == endSensor(moving) && !active) {
                    ranOn.run(); // near the far end of a short Block: far enough
                }
                break;
            default:
                break;
        }
    }

    private void measure(long nanos) {
        double seconds = (nanos - enteredNanos) / 1.0e9 - delaySeconds;
        if (seconds > 0) {
            speed = lengthMm / seconds;
            uncertainty = speed * Math.hypot(spreadSeconds.applyAsDouble(blockSensor),
                    spreadSeconds.applyAsDouble(endSensor(forward))) / seconds;
        }
    }

    /** Once the loco is in the Block at the end it is going to and out of the timed one, run on a little. */
    private void clearIfOut() {
        if (endSensor(moving).getKnownState() != Sensor.ACTIVE || blockSensor.getKnownState() == Sensor.ACTIVE) {
            return;
        }
        Phase was = phase;
        phase = Phase.RUNNING_ON;
        ranOn = () -> stop(() -> {
            atStart = !moving;
            if (was == Phase.CROSSING_BACK) {
                startRun();
            } else {
                done();
            }
        });
        startTimer(runOnMs, ranOn);
    }

    /** The timed Block's sensor has changed with the loco in it: if it stays clear the loco has left, unseen. */
    private void checkDropOut(boolean active) {
        stopDropOutTimer();
        if (!active) {
            dropOutTimer = new Timer(dropOutMs, e -> endNotSeen());
            dropOutTimer.setRepeats(false);
            dropOutTimer.start();
        }
    }

    private void endNotSeen() {
        fail(Bundle.getMessage("MatchEndNotSeen", blockSensor.getDisplayName(), endSensor(moving).getDisplayName()));
    }

    private void tooSlow() {
        if (blockSensor.getKnownState() == Sensor.ACTIVE) {
            stop(() -> move(Phase.RECOVERING, !forward));
        } else if (phase == Phase.IN_BLOCK) {
            endNotSeen();
        } else {
            stop(this::done); // it hasn't left the Block it was in
        }
    }

    private void stop(Runnable then) {
        phase = Phase.STOPPING;
        throttle.setSpeedSetting(0.0f);
        startTimer(stopMs, then);
    }

    private void done() {
        phase = Phase.IDLE;
        stopTimer();
        listener.measured(speed, uncertainty);
    }

    private void fail(String reason) {
        phase = Phase.IDLE;
        stopTimer();
        throttle.setSpeedSetting(0.0f);
        Listener told = listener;
        ThreadingUtil.runOnLayoutEventually(() -> told.failed(reason));
    }

    /** {@inheritDoc} */
    @Override
    public void cancel() {
        phase = Phase.IDLE;
        stopTimer();
        throttle.setSpeedSetting(0.0f);
        for (Sensor s : new Sensor[]{startSensor, blockSensor, finishSensor}) {
            s.removePropertyChangeListener(sensorListener);
        }
    }

    private void startTimer(int ms, Runnable r) {
        stopTimer();
        timer = new Timer(ms, e -> r.run());
        timer.setRepeats(false);
        timer.start();
    }

    private void stopTimer() {
        if (timer != null) {
            timer.stop();
            timer = null;
        }
        stopDropOutTimer();
    }

    private void stopDropOutTimer() {
        if (dropOutTimer != null) {
            dropOutTimer.stop();
            dropOutTimer = null;
        }
    }
}
