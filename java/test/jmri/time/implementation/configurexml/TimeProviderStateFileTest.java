package jmri.time.implementation.configurexml;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.ZonedDateTime;

import jmri.InstanceManager;
import jmri.jmrit.XmlFile;
import jmri.time.RateSetter;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.jdom2.Document;
import org.jdom2.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for {@link TimeProviderStateFile}. */
public class TimeProviderStateFileTest {

    private static final ZonedDateTime SAVED = ZonedDateTime.parse("1955-06-01T19:30-06:00[America/Denver]");
    private static final ZonedDateTime OTHER = ZonedDateTime.parse("2020-01-01T08:00-07:00[America/Denver]");

    @TempDir
    File folder;

    private File file;
    private InternalTimeProvider timeProvider;

    @Test
    public void testStateComesBack() throws IOException {
        setState(false, 4.0, SAVED);
        new TimeProviderStateFile().store(file);
        setState(true, 1.0, OTHER);
        assertTrue(new TimeProviderStateFile().load(file), "loaded");
        assertFalse(timeProvider.isRunning(), "stopped");
        assertEquals(4.0, timeProvider.getRate().getRate(), "rate");
        assertEquals(SAVED, timeProvider.getTime(), "time");
    }

    @Test
    public void testRunningStateComesBack() throws IOException {
        setState(true, 1.0, SAVED);
        new TimeProviderStateFile().store(file);
        timeProvider.stop();
        assertTrue(new TimeProviderStateFile().load(file), "loaded");
        assertTrue(timeProvider.isRunning(), "running");
    }

    @Test
    public void testComputerTimeProviderIsNotStored() throws Exception {
        new TimeProviderStateFile().store(file);
        Element root = new TimeProviderStateFile().rootFromFile(file);
        assertEquals(1, root.getChildren("timeProvider").size(), "only the internal time provider");
        assertEquals(timeProvider.getSystemName(),
                root.getChild("timeProvider").getChildText("systemName"));
    }

    @Test
    public void testFileValidates() throws Exception {
        new TimeProviderStateFile().store(file);
        TimeProviderStateFile validating = new TimeProviderStateFile();
        validating.setValidate(XmlFile.Validate.RequireSchema);
        Element root = validating.rootFromFile(file);
        assertEquals(1, root.getChildren("timeProvider").size(), "validated against timeproviderstates.xsd");
    }

    @Test
    public void testNoFile() {
        assertFalse(new TimeProviderStateFile().load(file), "nothing to load");
    }

    @Test
    public void testFileThatIsNotXml() throws IOException {
        setState(false, 4.0, SAVED);
        write("<timeProviderStates><timeProvider>");
        assertFalse(new TimeProviderStateFile().load(file), "not loaded");
        JUnitAppender.assertErrorMessageStartsWith("Unable to read the time provider states");
        assertEquals(4.0, timeProvider.getRate().getRate(), "rate unchanged");
        assertEquals(SAVED, timeProvider.getTime(), "time unchanged");
    }

    @Test
    public void testBadValuesAreSkipped() throws IOException {
        setState(true, 4.0, OTHER);
        write(states(entry(timeProvider.getSystemName(), "no", "0", "noon")));
        assertTrue(new TimeProviderStateFile().load(file), "loaded");
        JUnitAppender.assertErrorMessageStartsWith("Stored rate 0");
        JUnitAppender.assertErrorMessageStartsWith("Stored time noon");
        assertFalse(timeProvider.isRunning(), "stopped");
        assertEquals(4.0, timeProvider.getRate().getRate(), "rate unchanged");
        assertEquals(OTHER.toLocalDate(), timeProvider.getTime().toLocalDate(), "time unchanged");
    }

    @Test
    public void testUnknownTimeProviderIsSkipped() throws IOException {
        setState(true, 1.0, OTHER);
        write(states(entry("IUGone", "yes", "2.0", OTHER.toString())
                + entry(timeProvider.getSystemName(), "no", "4.0", SAVED.toString())));
        assertTrue(new TimeProviderStateFile().load(file), "loaded");
        assertEquals(4.0, timeProvider.getRate().getRate(), "rate");
        assertEquals(SAVED, timeProvider.getTime(), "time");
    }

    @Test
    public void testFailedStoreKeepsTheOldFile() throws IOException {
        setState(false, 4.0, SAVED);
        new TimeProviderStateFile().store(file);
        TimeProviderStateFile failing = new TimeProviderStateFile() {
            @Override
            public void writeXML(File f, Document doc) throws IOException {
                Files.writeString(f.toPath(), "<timeProviderStates>");
                throw new IOException("disk full");
            }
        };
        assertThrows(IOException.class, () -> failing.store(file));
        assertArrayEquals(new String[]{file.getName()}, folder.list(), "no other file");
        setState(true, 1.0, OTHER);
        assertTrue(new TimeProviderStateFile().load(file), "old file loaded");
        assertEquals(SAVED, timeProvider.getTime(), "time");
    }

    @Test
    public void testConsumersAreSkipped() throws Exception {
        String main = InstanceManager.getDefault(TimeProviderManager.class).getTimeProvider().getSystemName();
        setState(false, 4.0, SAVED);
        TimeProviderStateFile stateFile = new TimeProviderStateFile();
        stateFile.store(file);
        for (Element element : stateFile.rootFromFile(file).getChildren("timeProvider")) {
            assertNotEquals(main, element.getChildText("systemName"));
        }

        write(states(entry(main, "yes", "2.0", OTHER.toString())));
        assertTrue(stateFile.load(file), "loaded");
        assertFalse(timeProvider.isRunning(), "still stopped");
        assertEquals(4.0, timeProvider.getRate().getRate(), "rate unchanged");
        assertEquals(SAVED, timeProvider.getTime(), "time unchanged");
    }

    private void setState(boolean run, double rate, ZonedDateTime time) {
        if (run) {
            timeProvider.start();
        } else {
            timeProvider.stop();
        }
        ((RateSetter) timeProvider.getRate()).setRate(rate);
        timeProvider.setDateTime(time);
    }

    private static String states(String entries) {
        return "<timeProviderStates>" + entries + "</timeProviderStates>";
    }

    private static String entry(String name, String running, String rate, String time) {
        return "<timeProvider><systemName>" + name + "</systemName><isRunning>" + running
                + "</isRunning><rate>" + rate + "</rate><time>" + time + "</time></timeProvider>";
    }

    private void write(String text) throws IOException {
        Files.writeString(file.toPath(), text);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initTimeProviderManager();
        timeProvider = JUnitUtil.getInternalTimeProvider();
        file = new File(folder, TimeProviderStateFile.FILE_NAME);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
