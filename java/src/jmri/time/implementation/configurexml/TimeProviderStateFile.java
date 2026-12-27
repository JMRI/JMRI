package jmri.time.implementation.configurexml;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;

import javax.annotation.Nonnull;

import jmri.InstanceManager;
import jmri.Timebase;
import jmri.jmrit.XmlFile;
import jmri.time.Rate;
import jmri.time.RateSetter;
import jmri.time.RunSetter;
import jmri.time.TimeConsumer;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.TimeSetter;
import jmri.util.FileUtil;

import org.jdom2.Element;
import org.jdom2.JDOMException;
import org.jdom2.Namespace;

/**
 * Store and load the state of the time providers: the time, the rate and the
 * running state. The panel file has the other settings.
 *
 * @since 5.19.2
 */
public class TimeProviderStateFile extends XmlFile {

    /** The name of the file, in the user files folder. */
    public static final String FILE_NAME = "timeproviders.xml"; // NOI18N

    /**
     * Get the file for the active profile.
     *
     * @return the file, which might not exist
     */
    @Nonnull
    public static File getFile() {
        return new File(FileUtil.getUserFilesPath(), FILE_NAME);
    }

    /**
     * Store the state of all time providers that can set a part of it.
     * If this fails, the old file does not change.
     *
     * @param file the file
     * @throws IOException if the file cannot be written
     */
    public void store(@Nonnull File file) throws IOException {
        Element root = new Element("timeProviderStates");
        root.setAttribute("noNamespaceSchemaLocation", "http://jmri.org/xml/schema/timeproviderstates.xsd", // NOI18N
                Namespace.getNamespace("xsi", "http://www.w3.org/2001/XMLSchema-instance")); // NOI18N
        for (TimeProvider tp : InstanceManager.getDefault(TimeProviderManager.class).getNamedBeanSet()) {
            if (isFollowing(tp)) {
                continue;
            }
            Element element = new Element("timeProvider");
            if (tp instanceof RunSetter) {
                element.addContent(new Element("isRunning").addContent(tp.isRunning() ? "yes" : "no"));
            }
            if (tp.getRate() instanceof RateSetter) {
                element.addContent(new Element("rate").addContent(Double.toString(getUserRate(tp))));
            }
            if (tp instanceof TimeSetter) {
                element.addContent(new Element("time").addContent(tp.getTime().toString()));
            }
            if (element.getContentSize() > 0) {
                element.addContent(0, new Element("systemName").addContent(tp.getSystemName()));
                root.addContent(element);
            }
        }

        // write a new file first, so that a power failure does not destroy the old one
        Path folder = file.getAbsoluteFile().getParentFile().toPath();
        Files.createDirectories(folder);
        Path newFile = Files.createTempFile(folder, FILE_NAME, null);
        try {
            writeXML(newFile.toFile(), newDocument(root));
            replaceFile(newFile, file.toPath());
        } finally {
            Files.deleteIfExists(newFile);
        }
    }

    // its state is the state of the time provider that it follows
    private static boolean isFollowing(TimeProvider tp) {
        return tp instanceof TimeConsumer && ((TimeConsumer) tp).getFollowedTimeProvider() != null;
    }

    // Timebase adjusts the rate to follow a hardware clock, so ask it for the user rate.
    // This goes away with ClockControl.
    private static double getUserRate(TimeProvider tp) {
        Rate currentRate = InstanceManager.getDefault(TimeProviderManager.class).getTimeProvider().getRate();
        if (InstanceManager.containsDefault(Timebase.class) && tp.getRate() == currentRate) {
            return InstanceManager.getDefault(Timebase.class).userGetRate();
        }
        return tp.getRate().getRate();
    }

    // in one step if the file system can, so that there is always a complete file
    private static void replaceFile(Path newFile, Path file) throws IOException {
        try {
            Files.move(newFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(newFile, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Load the state of the time providers. A time provider that does not exist
     * and a value that is not valid are skipped.
     *
     * @param file the file
     * @return true if the file was read, false if it does not exist or is not valid
     */
    public boolean load(@Nonnull File file) {
        if (!file.exists()) {
            return false;
        }
        Element root;
        try {
            root = rootFromFile(file);
        } catch (JDOMException | IOException ex) {
            log.error("Unable to read the time provider states from {}", file, ex);
            return false;
        }
        TimeProviderManager manager = InstanceManager.getDefault(TimeProviderManager.class);
        for (Element element : root.getChildren("timeProvider")) {
            String name = element.getChildTextTrim("systemName");
            TimeProvider tp = name == null ? null : manager.getBySystemName(name);
            if (tp == null) {
                log.debug("No time provider {}, its state is skipped", name);
                continue;
            }
            if (isFollowing(tp)) {
                continue;
            }
            // the same order as the start options in InternalTimeProviderXml
            loadRun(tp, element.getChildTextTrim("isRunning"));
            loadRate(tp, element.getChildTextTrim("rate"));
            loadTime(tp, element.getChildTextTrim("time"));
        }
        return true;
    }

    private void loadRun(TimeProvider tp, String text) {
        if (text == null || !(tp instanceof RunSetter) || !((RunSetter) tp).canSetRun()) {
            return;
        }
        if ("yes".equals(text)) {
            ((RunSetter) tp).start();
        } else {
            ((RunSetter) tp).stop();
        }
    }

    private void loadRate(TimeProvider tp, String text) {
        Rate rate = tp.getRate();
        if (text == null || !(rate instanceof RateSetter) || !((RateSetter) rate).canSetRate()) {
            return;
        }
        try {
            double value = Double.parseDouble(text);
            if (rate.isRateInRange(value)) {
                ((RateSetter) rate).setRate(value);
            } else {
                log.error("Stored rate {} of {} is outside {} - {}, keeping {}", text, tp.getSystemName(),
                        rate.getMinimumRate(), rate.getMaximumRate(), rate.getRate());
            }
        } catch (NumberFormatException ex) {
            log.error("Stored rate {} of {} is not a number", text, tp.getSystemName());
        }
    }

    private void loadTime(TimeProvider tp, String text) {
        if (text == null || !(tp instanceof TimeSetter) || !((TimeSetter) tp).canSetTime()) {
            return;
        }
        try {
            ((TimeSetter) tp).setDateTime(ZonedDateTime.parse(text));
        } catch (DateTimeParseException ex) {
            log.error("Stored time {} of {} is not a ZonedDateTime", text, tp.getSystemName());
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TimeProviderStateFile.class);

}
