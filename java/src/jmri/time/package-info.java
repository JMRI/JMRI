/**
 * Time providers, and choosing the current one.
 * <p>
 * A {@link jmri.time.TimeProvider} gives the time. A clock shows the time, for
 * example a clock window, an icon on a panel or a hardware clock. Fast time and
 * real time come from the same kind of object. By default there are two time
 * providers: an internal one for the fast clock, and one that gives the
 * computer's time.
 * <p>
 * Every time provider has a time, a rate, and is either running or stopped. A
 * time provider that lets you change one of these implements an interface for it:
 * <ul>
 * <li>{@link jmri.time.TimeSetter} on the time provider, for the time
 * <li>{@link jmri.time.RateSetter} on the {@link jmri.time.Rate} object from
 * {@link jmri.time.TimeProvider#getRate()}, for the rate
 * <li>{@link jmri.time.RunSetter} on the time provider, to start and stop it
 * </ul>
 * The interface says what the time provider can ever do. Its {@code canSet...()}
 * method says whether it can do it right now. Check both before making a change.
 * <p>
 * The {@link jmri.time.TimeProviderManager} keeps all the time providers. Its
 * {@link jmri.time.CurrentTimeProviderHandler} picks the current one, and any
 * time provider can be picked if {@link jmri.time.TimeProvider#canBeCurrent()}
 * says so. Listen to the handler, not the time provider, to hear from whichever
 * one is current. Clocks show the time of the current time provider. The current
 * time provider can be different from the generator, which the others follow; see
 * {@link jmri.time.TimeProvider#canBeGenerator()}.
 * <p>
 * Code that uses {@link jmri.Timebase} doesn't need to know about any of this.
 * {@link jmri.time.implementation.DefaultTimebase} passes its calls on to the
 * current time provider.
 * <p>
 * A panel file stores each time provider in the {@code timeProviders} element of
 * its manager. A time provider stores its own settings, but not its time. The
 * internal time provider stores its rate, its running state and its start
 * options, and applies the start options when it loads. Any time provider that
 * can set its time can have a start time; see
 * {@link jmri.time.TimeSetter#getStartTime()}. The {@code timebase} element
 * stores the settings for the hardware clocks. {@link jmri.time.TimePreferences}
 * has the display options, which are kept with the profile and not in the panel
 * file.
 * <p>
 * The user can select in Preferences to keep the state of the time providers from
 * one session to the next. Then
 * {@link jmri.time.implementation.TimeProviderStateKeeper} stores the time, the
 * rate and the running state in a separate file. It restores them when the first
 * panel file loads, and they replace the start options.
 * <p>
 * Use time providers on the GUI thread; see
 * <a href="https://www.jmri.org/help/en/html/doc/Technical/Threads.shtml">JMRI threading</a>.
 */
// include empty DefaultAnnotation to avoid excessive recompilation
@edu.umd.cs.findbugs.annotations.DefaultAnnotation(value={})
package jmri.time;
