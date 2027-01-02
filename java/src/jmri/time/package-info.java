/**
 * Time providers, and how they follow each other.
 * <p>
 * A {@link jmri.time.TimeProvider} gives the time. A clock shows the time, for
 * example a clock window, an icon on a panel or a hardware clock. Fast time and
 * real time come from the same kind of object. By default there are three time
 * providers: an internal one for the fast clock, one that gives the computer's
 * time, and the main time provider, which follows one of the others.
 * <p>
 * Every time provider has a time, a rate and a
 * {@link jmri.time.TimeProvider.Status}: running, stopped or error. A time
 * provider with an error keeps its last time, and its rate is 0. It can have a
 * message that tells the cause. A time provider that lets you change one of these
 * implements an interface for it:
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
 * main time provider, from
 * {@link jmri.time.TimeProviderManager#getTimeProvider()}, follows the one that
 * the user selects. Listen to the main time provider to get the events of the
 * selected one. Clocks show the time of the main time provider.
 * <p>
 * A {@link jmri.time.TimeConsumer} is a time provider that can follow another
 * one. It gives the time of that time provider, and sends its events again. A
 * consumer can follow another consumer. The time provider at the end, which makes
 * its own time, is the generator. For example:
 * <pre>
 * main time provider, follows
 *     toggle time provider, follows
 *         internal time provider (the generator), or
 *         computer time provider
 * </pre>
 * {@link jmri.time.implementation.SelectTimeProvider} follows one time provider.
 * {@link jmri.time.implementation.ToggleTimeProvider} changes between two. If a
 * link is not set, it is the main time provider. A loop has no generator, so a
 * link that would make a loop is refused. The check includes the two links of a
 * toggle time provider, because it can change between them at any time. It does
 * not include links that the user can select later. If a time provider has an
 * error, the ones that follow it do not change to another one. A time provider
 * that another one follows can't be deleted.
 * <p>
 * Code that uses {@link jmri.Timebase} doesn't need to know about any of this.
 * {@link jmri.time.implementation.DefaultTimebase} passes its calls on to the
 * main time provider.
 * <p>
 * A panel file stores each time provider in the {@code timeProviders} element of
 * its manager. A time provider stores its own settings, but not its time. The
 * internal time provider stores its rate, its running state and its start
 * options, and applies the start options when it loads. Any time provider that
 * can set its time can have a start time; see
 * {@link jmri.time.TimeSetter#getStartTime()}. A consumer stores the names of the
 * time providers that it follows. They can be later in the file, so JMRI loads all
 * the time providers first, and then the links. The {@code timebase} element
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
