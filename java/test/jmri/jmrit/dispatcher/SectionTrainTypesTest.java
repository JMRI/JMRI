package jmri.jmrit.dispatcher;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import jmri.Block;
import jmri.ConfigureManager;
import jmri.InstanceManager;
import jmri.Section;
import jmri.SectionManager;
import jmri.Transit;
import jmri.jmrit.XmlFile;
import jmri.jmrit.display.layoutEditor.LayoutEditor;
import jmri.managers.configurexml.DefaultSectionManagerXml;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.jdom2.Element;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests for {@link SectionTrainTypes} and Dispatcher's use of it.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class SectionTrainTypesTest {

    private Section section;

    @Test
    public void testSetAndGet() {
        assertTrue(SectionTrainTypes.getNotFor(section).isEmpty(), "for every train by default");
        assertNull(section.getProperty(SectionTrainTypes.PROPERTY));
        SectionTrainTypes.setNotFor(section, Set.of(ActiveTrain.EXPRESS_FREIGHT));
        assertEquals(Set.of(ActiveTrain.EXPRESS_FREIGHT), SectionTrainTypes.getNotFor(section));
        ActiveTrain freight = mock(ActiveTrain.class);
        when(freight.getTrainType()).thenReturn(ActiveTrain.EXPRESS_FREIGHT);
        ActiveTrain passenger = mock(ActiveTrain.class);
        when(passenger.getTrainType()).thenReturn(ActiveTrain.LOCAL_PASSENGER);
        assertTrue(SectionTrainTypes.isClosedTo(section, freight));
        assertFalse(SectionTrainTypes.isClosedTo(section, passenger));
        SectionTrainTypes.setNotFor(section, Set.of());
        assertNull(section.getProperty(SectionTrainTypes.PROPERTY), "property removed when for all");
        assertEquals(7, SectionTrainTypes.getTypes().length);
        assertFalse(SectionTrainTypes.getName(ActiveTrain.MOW).isEmpty());
    }

    @Test
    public void testSavedWithTheSection() {
        SectionTrainTypes.setNotFor(section, Set.of(ActiveTrain.MOW, ActiveTrain.LOCAL_FREIGHT));
        Element e = new DefaultSectionManagerXml().store(InstanceManager.getDefault(SectionManager.class));
        assertNotNull(e);
        String xml = new org.jdom2.output.XMLOutputter().outputString(e);
        assertTrue(xml.contains(SectionTrainTypes.PROPERTY), xml);
    }

    @Test
    public void testSavedFileIsValid(@TempDir File dir) throws Exception {
        // a Section with Blocks and a train type it is not for, stored in a panel file, must pass the schema
        SectionTrainTypes.setNotFor(section, Set.of(ActiveTrain.LOCAL_FREIGHT, ActiveTrain.EXPRESS_FREIGHT));
        JUnitUtil.initConfigureManager();
        ConfigureManager cm = InstanceManager.getDefault(ConfigureManager.class);
        cm.registerConfig(InstanceManager.getDefault(SectionManager.class), jmri.Manager.SECTIONS);
        File file = new File(dir, "notfor.xml");
        assertTrue(cm.storeConfig(file));
        XmlFile xf = new XmlFile() {
        };
        xf.setValidate(XmlFile.Validate.CheckDtdThenSchema);
        Element section = xf.rootFromFile(file).getChild("sections").getChild("section");
        List<String> order = new ArrayList<>();
        for (Element child : section.getChildren()) {
            order.add(child.getName());
        }
        assertEquals("properties", order.get(order.size() - 1), "properties after the Block entries: " + order);
    }

    @Test
    @DisabledIfHeadless
    public void testDispatcherDoesNotAllocate() {
        LayoutEditor le = new LayoutEditor("Section Train Types Test");
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        DispatcherFrame d = InstanceManager.getDefault(DispatcherFrame.class);
        d.setAutoAllocate(true); // no dialog
        ActiveTrain train = mock(ActiveTrain.class);
        when(train.getTrainName()).thenReturn("Train");
        when(train.getActiveTrainName()).thenReturn("Train");
        when(train.getNextTrain()).thenReturn("");
        when(train.getTransit()).thenReturn(mock(Transit.class));
        when(train.getTrainType()).thenReturn(ActiveTrain.EXPRESS_FREIGHT);
        when(train.getTrainTypeText()).thenReturn("EXPRESS_FREIGHT");
        SectionTrainTypes.setNotFor(section, Set.of(ActiveTrain.EXPRESS_FREIGHT));
        AllocationRequest ar = new AllocationRequest(section, 1, Section.FORWARD, train);
        assertNull(d.allocateSection(ar, null), "not allocated");
        assertEquals(Section.FREE, section.getState());
        JUnitUtil.dispose(d);
        JUnitUtil.dispose(le);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initSectionManager();
        section = InstanceManager.getDefault(SectionManager.class).createNewSection("Goods Loop");
        section.addBlock(new Block("IB1", "Loop"));
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.clearShutDownManager();
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}
