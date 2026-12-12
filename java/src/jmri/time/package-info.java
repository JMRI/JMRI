/**
 * Clocks, and choosing which one JMRI follows.
 * <p>
 * A clock is a {@link jmri.time.TimeProvider}. Fast clocks and real-time clocks
 * are the same kind of object. JMRI creates two: an internal fast clock and a
 * clock that shows the computer's time.
 * <p>
 * Every clock has a time, a rate, and is either running or stopped. A clock that
 * lets you change one of these implements an interface for it:
 * <ul>
 * <li>{@link jmri.time.TimeSetter} on the clock, for the time
 * <li>{@link jmri.time.RateSetter} on the {@link jmri.time.Rate} object from
 * {@link jmri.time.TimeProvider#getRate()}, for the rate
 * <li>{@link jmri.time.RunSetter} on the clock, to start and stop it
 * </ul>
 * The interface says what the clock can ever do. Its {@code canSet...()} method
 * says whether it can do it right now. Check both before making a change.
 * <p>
 * The {@link jmri.time.TimeProviderManager} keeps all the clocks. Its
 * {@link jmri.time.CurrentTimeProviderHandler} picks the current one, and any
 * clock can be picked if {@link jmri.time.TimeProvider#canBeCurrent()} says so.
 * Listen to the handler, not the clock, to hear from whichever clock is current.
 * The current clock is the clock that JMRI shows. It does not need to be the
 * generator, the clock that the other clocks follow; see
 * {@link jmri.time.TimeProvider#canBeGenerator()}.
 * <p>
 * Code that uses {@link jmri.Timebase} doesn't need to know about any of this.
 * {@link jmri.time.implementation.DefaultTimebase} passes its calls on to the
 * current clock.
 * <p>
 * A panel file stores each clock in the {@code timeProviders} element of its
 * manager. A clock stores its rate, its running state and its start options,
 * but not its time. A clock that can set its time can have a start time; see
 * {@link jmri.time.TimeSetter#getStartTime()}. The internal clock also has a
 * start rate and a start run state. A clock applies its start options when it
 * loads. The {@code timebase} element stores the settings for the hardware
 * clocks. {@link jmri.time.TimePreferences} has the display options, which are
 * kept with the profile and not in the panel file.
 * <p>
 * Use clocks on the GUI thread; see
 * <a href="https://www.jmri.org/help/en/html/doc/Technical/Threads.shtml">JMRI threading</a>.
 */
// include empty DefaultAnnotation to avoid excessive recompilation
@edu.umd.cs.findbugs.annotations.DefaultAnnotation(value={})
package jmri.time;
