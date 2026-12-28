package jmri.jmrit.roster;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.*;

import jmri.InstanceManager;
import jmri.util.*;

import org.jdom2.JDOMException;
import org.junit.jupiter.api.*;

/**
 * Tests for the jmrit.roster.RosterEntry class.
 *
 * @author Bob Jacobsen Copyright (C) 2001, 2002, 2018, 2025
 */
public class RosterEntryTest {

    @Test
    public void testCreate() {
        RosterEntry r = new RosterEntry("file here");
        Assertions.assertEquals("file here", r.getFileName(), "file name ");
        Assertions.assertEquals("3", r.getDccAddress(), "DCC Address ");
        Assertions.assertEquals("", r.getRoadName(), "road name ");
        Assertions.assertEquals("", r.getRoadNumber(), "road number ");
        Assertions.assertEquals("", r.getMfg(), "manufacturer ");
        Assertions.assertEquals("", r.getDecoderModel(), "model ");
        Assertions.assertEquals("", r.getDecoderFamily(), "family ");
        Assertions.assertEquals("", r.getProgrammingModes(), "programmingModes ");
    }

    @Test
    public void testPartialLoad() {
        // create Element
        org.jdom2.Element e = new org.jdom2.Element("locomotive")
                .setAttribute("id", "our id 1")
                .setAttribute("fileName", "file here")
                .setAttribute("roadNumber", "431")
                .setAttribute("roadName", "SP")
                .setAttribute("mfg", "Athearn")
                .setAttribute("dccAddress", "1234")
                .addContent(
                        new org.jdom2.Element("locoaddress").addContent(
                                new org.jdom2.Element("dcclocoaddress")
                                .setAttribute("number", "1234")
                                .setAttribute("longaddress", "yes")
                        )
                ); // end create element

        RosterEntry r = new RosterEntry(e);
        // check
        Assertions.assertEquals("file here", r.getFileName(), "file name ");
        Assertions.assertEquals("1234", r.getDccAddress(), "DCC Address ");
        Assertions.assertEquals("SP", r.getRoadName(), "road name ");
        Assertions.assertEquals("431", r.getRoadNumber(), "road number ");
        Assertions.assertEquals("Athearn", r.getMfg(), "manufacturer ");
        Assertions.assertEquals("", r.getDecoderModel(), "model ");
        Assertions.assertEquals("", r.getDecoderFamily(), "family ");
        Assertions.assertEquals("", r.getProgrammingModes(), "programmingModes ");
    }

    @Test
    public void testEmptyLoad() {
        // create Element
        org.jdom2.Element e = new org.jdom2.Element("locomotive")
                .setAttribute("id", "our id 2")
                .setAttribute("fileName", "file here"); // end create element

        RosterEntry r = new RosterEntry(e) {
            @Override
            protected void warnShortLong(String s) {
            }
        };
        // check
        Assertions.assertEquals("file here", r.getFileName(), "file name ");
        Assertions.assertEquals("3", r.getDccAddress(), "DCC Address ");
        Assertions.assertEquals("", r.getRoadName(), "road name ");
        Assertions.assertEquals("", r.getRoadNumber(), "road number ");
        Assertions.assertEquals("", r.getMfg(), "manufacturer ");
        Assertions.assertEquals("", r.getDecoderModel(), "model ");
        Assertions.assertEquals("", r.getDecoderFamily(), "family ");
        Assertions.assertEquals("", r.getProgrammingModes(), "programmingModes ");
    }

    @Test
    public void testFullLoad() {
        // create Element
        org.jdom2.Element e = new org.jdom2.Element("locomotive")
                .setAttribute("id", "our id 3")
                .setAttribute("fileName", "file here")
                .setAttribute("roadNumber", "431")
                .setAttribute("roadName", "SP")
                .setAttribute("mfg", "Athearn")
                .setAttribute("dccAddress", "1234")
                .setAttribute("decoderModes", "AMODE")
                .addContent(new org.jdom2.Element("decoder")
                        .setAttribute("family", "91")
                        .setAttribute("model", "33")
                ); // end create element

        RosterEntry r = new RosterEntry(e) {
            @Override
            protected void warnShortLong(String s) {
            }
        };

        // check
        Assertions.assertEquals("file here", r.getFileName(), "file name ");
        Assertions.assertEquals("1234", r.getDccAddress(), "DCC Address ");
        Assertions.assertEquals("SP", r.getRoadName(), "road name ");
        Assertions.assertEquals("431", r.getRoadNumber(), "road number ");
        Assertions.assertEquals("Athearn", r.getMfg(), "manufacturer ");
        Assertions.assertEquals("33", r.getDecoderModel(), "model ");
        Assertions.assertEquals("91", r.getDecoderFamily(), "family ");
        Assertions.assertEquals("AMODE", r.getProgrammingModes(), "programmingModes ");
    }

    @Test
    public void testFromSchemaFile() throws JDOMException, IOException {

        // Create a RosterEntry from a test xml file
        // This one references the Schema version
        RosterEntry r = RosterEntry.fromFile(new File("java/test/jmri/jmrit/roster/ACL1012-Schema.xml"));

        // check for various values
        Assertions.assertEquals("ACL1012-Schema.xml", r.getFileName(), "file name ");
        Assertions.assertEquals("1012", r.getDccAddress(), "DCC Address ");
        Assertions.assertEquals("Atlantic Coast Line", r.getRoadName(), "road name ");
        Assertions.assertEquals("1012", r.getRoadNumber(), "road number ");
        Assertions.assertEquals("Synch Diesel Sound 1812 - N Scale Atlas Short Board Dropin", r.getDecoderModel(), "model ");
        Assertions.assertEquals("Brilliance Sound Decoders", r.getDecoderFamily(), "family ");
    }

    @Test
    public void testFromDtdFile() throws JDOMException, IOException {

        // Create a RosterEntry from a test xml file
        // This one references the DTD to make sure that still works
        // post migration
        RosterEntry r = RosterEntry.fromFile(new File("java/test/jmri/jmrit/roster/ACL1012-DTD.xml"));

        // check for various values
        Assertions.assertEquals("ACL1012-DTD.xml", r.getFileName(), "file name ");
        Assertions.assertEquals("1012", r.getDccAddress(), "DCC Address ");
        Assertions.assertEquals("Atlantic Coast Line", r.getRoadName(), "road name ");
        Assertions.assertEquals("1012", r.getRoadNumber(), "road number ");
        Assertions.assertEquals("Synch Diesel Sound 1812 - N Scale Atlas Short Board Dropin", r.getDecoderModel(), "model ");
        Assertions.assertEquals("Brilliance Sound Decoders", r.getDecoderFamily(), "family ");
        Assertions.assertEquals("", r.getProgrammingModes(), "programmingModes ");
    }

    @Test
    public void testFromExistingEntry() throws JDOMException, IOException {

        RosterEntry re = new RosterEntry(RosterEntry.fromFile(
            new File("java/test/jmri/jmrit/roster/ACL1012-Schema.xml")),"New pID");
        Assertions.assertNotNull(re);
        Assertions.assertEquals( "New pID", re.getId());
        Assertions.assertNull( re.getFileName(), "no file name");
        Assertions.assertEquals( "1012", re.getDccAddress(), "DCC Address");
        Assertions.assertEquals( "Atlantic Coast Line", re.getRoadName(), "road name");
        Assertions.assertEquals( "1012", re.getRoadNumber(), "road number");
        Assertions.assertEquals( "Synch Diesel Sound 1812 - N Scale Atlas Short Board Dropin", re.getDecoderModel());
        Assertions.assertEquals( "Brilliance Sound Decoders", re.getDecoderFamily(), "family");
    }

    @Test
    public void testStoreFunctionLabel() {
        RosterEntry r = new RosterEntry("file here");

        r.setFunctionLabel(3, "tree");
        Assertions.assertEquals("tree", r.getFunctionLabel(3));
        Assertions.assertNull(r.getFunctionLabel(4));
    }

    @Test
    public void testModifyDateUnparseable() {
        RosterEntry r = new RosterEntry("file here");

        r.setId("test Id");
        r.setDateUpdated("unparseable date");

        jmri.util.JUnitAppender.assertWarnMessage("Unable to parse \"unparseable date\" as a date in roster entry \"test Id\".");
    }

    @Test
    public void testDateFormatHistoric() {
        RosterEntry r = new RosterEntry("file here");

        r.setId("test Id");
        TimeZone tz = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("GMT-7"));
            r.setDateUpdated("03-Oct-2015 11:19:12"); // this is in local time
        } finally {
            TimeZone.setDefault(tz);
        }

        Assertions.assertTrue(JUnitAppender.verifyNoBacklog());
        Assertions.assertEquals("2015-10-03T18:19:12.000+00:00", r.getDateUpdated());
    }

    @Test
    public void testDateFormatISO() {
        RosterEntry r = new RosterEntry("file here");

        r.setId("test Id");
        r.setDateUpdated("2018-03-05T02:34:55Z");

        Assertions.assertTrue(JUnitAppender.verifyNoBacklog());
        Assertions.assertEquals("2018-03-05T02:34:55.000+00:00", r.getDateUpdated());
    }

    @Test
    public void testDateFormatPreviousJackson() {
        RosterEntry r = new RosterEntry("file here");

        r.setId("test Id");
        r.setDateUpdated("2018-03-05T02:34:55.000+0000");

        Assertions.assertTrue(JUnitAppender.verifyNoBacklog());
        Assertions.assertEquals("2018-03-05T02:34:55.000+00:00", r.getDateUpdated());

    }

    @Test
    public void testDateFormatTraditional() throws java.text.ParseException {
        RosterEntry r = new RosterEntry("file here");

        r.setId("test Id");

        TimeZone tz = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("GMT-7"));
            r.setDateUpdated("Mar 2, 2016 9:57:04 AM"); // this is in local time
        } finally {
            TimeZone.setDefault(tz);
        }

        Assertions.assertTrue(JUnitAppender.verifyNoBacklog());

        // convert that same local time in ISO format and compare
        Assertions.assertEquals("2016-03-02T16:57:04.000+00:00", r.getDateUpdated());
    }

    @Test
    public void testStoreFunctionLockable() {
        RosterEntry r = new RosterEntry("file here");

        r.setFunctionLabel(3, "tree");
        r.setFunctionLockable(3, true);

        r.setFunctionLabel(4, "fort");
        r.setFunctionLockable(4, false);

        Assertions.assertEquals("tree", r.getFunctionLabel(3));
        Assertions.assertTrue(r.getFunctionLockable(3));
        Assertions.assertEquals("fort", r.getFunctionLabel(4));
        Assertions.assertFalse(r.getFunctionLockable(4));
        Assertions.assertNull(r.getFunctionLabel(5));

    }

    @Test
    public void testSetAndGet() {
        RosterEntry r = new RosterEntry("file here");
        r.setId("New One");
        r.setDccAddress("6");
        r.setRoadName("SNCF");
        r.setRoadNumber("3601");
        r.setMfg("Lima");
        r.setDeveloperID("23");
        r.setManufacturerID("100");
        r.setProgrammingModes("A,B");
        r.setComment("notes");
        r.setDecoderFamily("fam1");
        r.setDecoderModel("model A");

        Assertions.assertEquals("file here", r.getFileName(), "file name ");
        Assertions.assertEquals("New One", r.getId(), "ID ");
        Assertions.assertEquals("6", r.getDccAddress(), "DCC Address ");
        Assertions.assertEquals("SNCF", r.getRoadName(), "road name ");
        Assertions.assertEquals("3601", r.getRoadNumber(), "road number ");
        Assertions.assertEquals("Lima", r.getMfg(), "manufacturer ");
        Assertions.assertEquals("23", r.getDeveloperID(), "developerID ");
        Assertions.assertEquals("100", r.getManufacturerID(), "manufacturer ID ");
        Assertions.assertEquals("A,B", r.getProgrammingModes(), "programming modes ");
        Assertions.assertEquals("notes", r.getComment(), "comment ");
        Assertions.assertEquals("fam1", r.getDecoderFamily(), "family ");
        Assertions.assertEquals("model A", r.getDecoderModel(), "model ");
    }

    @Test
    public void testXmlLoadStore() {
        // create Element
        org.jdom2.Element e = new org.jdom2.Element("locomotive")
                .setAttribute("id", "our id 4")
                .setAttribute("fileName", "file here")
                .setAttribute("roadNumber", "431")
                .setAttribute("roadName", "SP")
                .setAttribute("mfg", "Athearn")
                .setAttribute("dccAddress", "1234")
                .addContent(new org.jdom2.Element("decoder")
                        .setAttribute("family", "91")
                        .setAttribute("model", "33")
                        .setAttribute("comment", "decoder comment")
                ); // end create element

        RosterEntry r = new RosterEntry(e) {
            @Override
            protected void warnShortLong(String s) {
            }
        };

        org.jdom2.Element o = r.store();
        // check
        Assertions.assertEquals(e.toString(), o.toString(), "XML Element ");
        Assertions.assertEquals("91", o.getChild("decoder").getAttribute("family").getValue(), "family ");
        Assertions.assertEquals("33", o.getChild("decoder").getAttribute("model").getValue(), "model ");
        Assertions.assertEquals("decoder comment", o.getChild("decoder").getAttribute("comment").getValue(), "comment");
        Assertions.assertEquals("28", o.getChild("decoder").getAttribute("maxFnNum").getValue(), "default maxFnNum ");
    }

    @Test
    public void testXmlFunctionLabelsLoadStore() {
        // create Element
        org.jdom2.Element e = new org.jdom2.Element("locomotive")
                .setAttribute("id", "our id 4")
                .setAttribute("fileName", "file here")
                .setAttribute("roadNumber", "431")
                .setAttribute("roadName", "SP")
                .setAttribute("mfg", "Athearn")
                .setAttribute("dccAddress", "1234")
                .setAttribute("decoderModes", "BMODE")
                .addContent(new org.jdom2.Element("decoder")
                        .setAttribute("family", "91")
                        .setAttribute("model", "33")
                )
                .addContent(new org.jdom2.Element("functionlabels")
                        .addContent(new org.jdom2.Element("functionlabel")
                                .setAttribute("num", "2")
                                .setAttribute("lockable", "true")
                                .addContent("label 2")
                        )
                        .addContent(new org.jdom2.Element("functionlabel")
                                .setAttribute("num", "3")
                                .setAttribute("lockable", "false")
                                .addContent("label 3")
                        )
                ); // end create element

        RosterEntry r = new RosterEntry(e) {
            @Override
            protected void warnShortLong(String s) {
            }
        };

        // check loaded
        Assertions.assertNull(r.getFunctionLabel(1));
        Assertions.assertEquals("label 2", r.getFunctionLabel(2));
        Assertions.assertTrue(r.getFunctionLockable(2), "lockable 2");
        Assertions.assertEquals("label 3", r.getFunctionLabel(3));
        Assertions.assertFalse(r.getFunctionLockable(3), "lockable 2");
        Assertions.assertNull(r.getFunctionLabel(4));

        org.jdom2.Element o = r.store();

        // check stored element
        Assertions.assertEquals("2", o.getChild("functionlabels").getChild("functionlabel").getAttribute("num").getValue(), "num 2");
        Assertions.assertEquals("true", o.getChild("functionlabels").getChild("functionlabel").getAttribute("lockable").getValue(), "lockable 2");
        Assertions.assertEquals("label 2", o.getChild("functionlabels").getChild("functionlabel").getText(), "label 2");
    }

    @Test
    public void testEnsureFilenameExistsNew() {
        RosterEntry r = new RosterEntry();
        Assertions.assertNull(r.getFileName(), "initial filename ");
        r.setId("test Roster Entry 123456789ABC");
        Assertions.assertEquals("test Roster Entry 123456789ABC", r.getId(), "initial ID ");
        File f = new File(Roster.getDefault().getRosterFilesLocation() + "test_Roster_Entry_123456789ABC.xml");
        if (f.exists()) {
            Assertions.assertTrue(f.delete());
        }
        r.ensureFilenameExists();
        Assertions.assertEquals("test_Roster_Entry_123456789ABC.xml", r.getFileName(), "final filename ");
        if (f.exists()) {
            Assertions.assertTrue(f.delete());  // clean up afterwards
        }
    }

    @Test
    public void testEnsureFilenameExistsOld() throws IOException {
        FileUtil.createDirectory(Roster.getDefault().getRosterFilesLocation());
        RosterEntry r = new RosterEntry();
        Assertions.assertNull(r.getFileName(), "initial filename ");
        r.setId("test Roster Entry 123456789ABC");
        Assertions.assertEquals("test Roster Entry 123456789ABC", r.getId(), "initial ID ");
        File f1 = new File(Roster.getDefault().getRosterFilesLocation() + "test_Roster_Entry_123456789ABC.xml");
        if (!f1.exists()) {
            try ( FileOutputStream f = new FileOutputStream(f1)) { // create a dummy
                f.write(0);
            }
        }
        File f2 = new File(Roster.getDefault().getRosterFilesLocation() + "test_Roster_Entry_123456789ABC0.xml");
        if (!f2.exists()) {
            try ( FileOutputStream f = new FileOutputStream(f2)) { // create a dummy
                f.write(0);
            }
        }
        r.ensureFilenameExists();
        Assertions.assertEquals("test_Roster_Entry_123456789ABC1.xml", r.getFileName(), "final filename ");
        if (f1.exists()) {
            Assertions.assertTrue(f1.delete());  // clean up afterwards
        }
        if (f2.exists()) {
            Assertions.assertTrue(f2.delete());
        }
    }

    @Test
    public void testNoAttribute() {
        RosterEntry r = new RosterEntry();
        Assertions.assertNull(r.getAttribute("foo"));
    }

    @Test
    public void testOneAttribute() {
        RosterEntry r = new RosterEntry();
        r.putAttribute("foo", "bar");
        Assertions.assertEquals("bar", r.getAttribute("foo"));
    }

    @Test
    public void testReplaceAttribute() {
        RosterEntry r = new RosterEntry();
        r.putAttribute("foo", "bar");
        r.putAttribute("foo", "a nicer bar");
        Assertions.assertEquals("a nicer bar", r.getAttribute("foo"));
    }

    @Test
    public void testNullAttributeValue() {
        RosterEntry r = new RosterEntry();
        r.putAttribute("foo", "bar");
        r.putAttribute("foo", null);
        Assertions.assertNull(r.getAttribute("foo"));
    }

    @Test
    public void testAttributeList() {
        RosterEntry r = new RosterEntry();
        String[] k = { "key 1", "key 2", "key 3" };
        String[] v = { "value 1", "value 2", "value 3" };
        for (int i = 0; i < 3; i++) {
            r.putAttribute(k[i], v[i]);
        }
        java.util.Set<String> l = r.getAttributes();
        Assertions.assertEquals(3, l.size(), "number returned"); // 3 elements
        Assertions.assertTrue(l.containsAll(java.util.Arrays.asList(k))); // all keys in
        for (int i = 0; i < 3; i++) { // all values match
            Assertions.assertEquals(r.getAttribute(k[i]), v[i]);
        }
    }

    @Test
    public void testXmlAttributesLoadStore() {
        // create Element
        org.jdom2.Element e = new org.jdom2.Element("locomotive")
                .setAttribute("id", "our id 4")
                .setAttribute("fileName", "file here")
                .setAttribute("roadNumber", "431")
                .setAttribute("roadName", "SP")
                .setAttribute("mfg", "Athearn")
                .setAttribute("dccAddress", "1234")
                .addContent(new org.jdom2.Element("decoder")
                        .setAttribute("family", "91")
                        .setAttribute("model", "33")
                )
                .addContent(new org.jdom2.Element("attributepairs")
                        .addContent(new org.jdom2.Element("keyvaluepair")
                                .addContent(new org.jdom2.Element("key")
                                        .addContent("key 1")
                                )
                                .addContent(new org.jdom2.Element("value")
                                        .addContent("value 1")
                                )
                        )
                        .addContent(new org.jdom2.Element("keyvaluepair")
                                .addContent(new org.jdom2.Element("key")
                                        .addContent("key 2")
                                )
                                .addContent(new org.jdom2.Element("value")
                                        .addContent("value 2")
                                )
                        )
                ); // end create element

        RosterEntry r = new RosterEntry(e) {
            @Override
            protected void warnShortLong(String s) {
            }
        };

        Assertions.assertEquals("value 1", r.getAttribute("key 1"));
        Assertions.assertEquals("value 2", r.getAttribute("key 2"));
        Assertions.assertNull(r.getAttribute("key 4"));
    }

    @Test
    public void testStoreAttribute() {
        RosterEntry r = new RosterEntry("dummy filename");
        r.putAttribute("foo", "bar");

        org.jdom2.Element e = r.store();
        Assertions.assertNotNull(e);
        Assertions.assertNotNull(e.getChild("attributepairs"));
        Assertions.assertNotNull(e.getChild("attributepairs")
                .getChild("keyvaluepair"));
        Assertions.assertNotNull(e.getChild("attributepairs")
                .getChild("keyvaluepair")
                .getChild("key"));
        Assertions.assertNotNull(e.getChild("attributepairs")
                .getChild("keyvaluepair")
                .getChild("value"));
        Assertions.assertEquals("foo", e.getChild("attributepairs")
                .getChild("keyvaluepair")
                .getChild("key").getText());
        Assertions.assertNotNull(e.getChild("attributepairs")
                .getChild("keyvaluepair")
                .getChild("value").getText(), "bar");
    }

    @Test
    public void testToString() {
        Assertions.assertEquals("[RosterEntry: id 3 file here SP 431 Athearn   14  35 91     ]",
            RosterEntryImplementations.id3().toString());
    }

    @Test
    public void testTrainLengthAndDetection() {
        RosterEntry r = new RosterEntry();
        Assertions.assertNull(r.getTrainLengthMm(), "not known at first");
        Assertions.assertNull(r.getTrainDetection(), "not known at first");
        r.setTrainLengthMm(2300.0);
        r.setTrainDetection(jmri.TrainRecord.Detection.HEAD_ONLY);
        Assertions.assertEquals(2300.0, r.getTrainLengthMm());
        Assertions.assertEquals(jmri.TrainRecord.Detection.HEAD_ONLY, r.getTrainDetection());
        Assertions.assertEquals("HEAD_ONLY", r.getAttribute(RosterEntry.ATTRIBUTE_TRAIN_DETECTION));
        r.putAttribute(RosterEntry.ATTRIBUTE_TRAIN_LENGTH, "long");
        r.putAttribute(RosterEntry.ATTRIBUTE_TRAIN_DETECTION, "CUSTOM");
        Assertions.assertNull(r.getTrainLengthMm(), "not a length");
        Assertions.assertNull(r.getTrainDetection(), "a loco has no markers of its own");
        r.setTrainLengthMm(null);
        r.setTrainDetection(null);
        Assertions.assertNull(r.getAttribute(RosterEntry.ATTRIBUTE_TRAIN_LENGTH), "removed");
        Assertions.assertNull(r.getAttribute(RosterEntry.ATTRIBUTE_TRAIN_DETECTION), "removed");
        Assertions.assertThrows(IllegalArgumentException.class, () -> r.setTrainLengthMm(0.0));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> r.setTrainDetection(jmri.TrainRecord.Detection.CUSTOM));
    }

    @Test
    public void testWheelOverhang() {
        RosterEntry r = new RosterEntry("file here");
        Assertions.assertNull(r.getWheelOverhangMm(true), "not known at first");
        r.setWheelOverhangMm(true, 21.5);
        r.setWheelOverhangMm(false, 0.0);
        Assertions.assertEquals(21.5, r.getWheelOverhangMm(true), "front");
        Assertions.assertEquals(0.0, r.getWheelOverhangMm(false), "rear, none");
        Assertions.assertEquals("21.5", r.getAttribute(RosterEntry.ATTRIBUTE_FRONT_OVERHANG), "kept as an attribute");
        r.setWheelOverhangMm(true, null);
        Assertions.assertNull(r.getAttribute(RosterEntry.ATTRIBUTE_FRONT_OVERHANG), "removed");
        r.putAttribute(RosterEntry.ATTRIBUTE_REAR_OVERHANG, "about 20");
        Assertions.assertNull(r.getWheelOverhangMm(false), "an attribute that isn't a length");
        Assertions.assertThrows(IllegalArgumentException.class, () -> r.setWheelOverhangMm(true, -1.0));
    }

    private static RosterEntry entry(org.jdom2.Element e) {
        return new RosterEntry(e) {
            @Override
            protected void warnShortLong(String s) {
            }
        };
    }

    private static org.jdom2.Element locomotive(String id) {
        return new org.jdom2.Element("locomotive")
                .setAttribute("id", id)
                .setAttribute("fileName", id + ".xml")
                .setAttribute("dccAddress", "3")
                .addContent(new org.jdom2.Element("decoder").setAttribute("family", "f").setAttribute("model", "m"));
    }

    @Test
    public void testFunctionRoles() {
        RosterEntry r = entry(locomotive("roles"));
        Assertions.assertTrue(r.getFunctionRoles(4).isEmpty(), "none until given");

        r.setFunctionRoles(4, EnumSet.of(FunctionRole.MOMENTUM_OFF, FunctionRole.BRAKE));
        Assertions.assertEquals(EnumSet.of(FunctionRole.MOMENTUM_OFF, FunctionRole.BRAKE), r.getFunctionRoles(4));
        Assertions.assertEquals(List.of(4), r.getFunctionsWithRole(FunctionRole.BRAKE));
        Assertions.assertTrue(r.getFunctionsWithRole(FunctionRole.LOAD).isEmpty());

        // the shunting role is the shunting function, on one function only
        r.setFunctionRoles(3, EnumSet.of(FunctionRole.SHUNTING, FunctionRole.MOMENTUM_OFF));
        Assertions.assertEquals("F3", r.getShuntingFunction());
        Assertions.assertEquals(List.of(3, 4), r.getFunctionsWithRole(FunctionRole.MOMENTUM_OFF));
        r.setFunctionRoles(6, EnumSet.of(FunctionRole.SHUNTING));
        Assertions.assertEquals("F6", r.getShuntingFunction(), "moved to F6");
        Assertions.assertEquals(EnumSet.of(FunctionRole.MOMENTUM_OFF), r.getFunctionRoles(3), "F3 keeps its other role");
        r.setFunctionRoles(6, EnumSet.noneOf(FunctionRole.class));
        Assertions.assertEquals("", r.getShuntingFunction(), "taken away");

        // an entry made the old way, with a shunting function, has the shunting role
        r.setShuntingFunction("F2");
        Assertions.assertEquals(EnumSet.of(FunctionRole.SHUNTING), r.getFunctionRoles(2));
    }

    @Test
    public void testFunctionRolesStoredAndRead() {
        RosterEntry r = entry(locomotive("roles"));
        r.setFunctionLabel(4, "Brake");
        r.setFunctionRoles(4, EnumSet.of(FunctionRole.BRAKE));
        r.setFunctionRoles(9, EnumSet.of(FunctionRole.DRIVE_HOLD, FunctionRole.MOMENTUM_OFF)); // no label
        r.setFunctionLabel(1, "Bell"); // no roles

        org.jdom2.Element stored = r.store();
        Map<String, org.jdom2.Element> labels = new HashMap<>();
        for (org.jdom2.Element fn : stored.getChild("functionlabels").getChildren(RosterEntry.FUNCTION_LABEL)) {
            labels.put(fn.getAttributeValue("num"), fn);
        }
        Assertions.assertEquals("BRAKE", labels.get("4").getAttributeValue("roles"));
        Assertions.assertEquals("MOMENTUM_OFF DRIVE_HOLD", labels.get("9").getAttributeValue("roles"),
                "a function with roles and no label is kept too");
        Assertions.assertNull(labels.get("1").getAttributeValue("roles"), "no attribute without roles");

        RosterEntry read = entry(stored);
        Assertions.assertEquals(EnumSet.of(FunctionRole.BRAKE), read.getFunctionRoles(4));
        Assertions.assertEquals(EnumSet.of(FunctionRole.DRIVE_HOLD, FunctionRole.MOMENTUM_OFF), read.getFunctionRoles(9));
        Assertions.assertEquals("Brake", read.getFunctionLabel(4));
        Assertions.assertTrue(read.getFunctionRoles(1).isEmpty());
    }

    @Test
    public void testFunctionRoleNotKnownIsLeftOut() {
        org.jdom2.Element e = locomotive("newer");
        e.addContent(new org.jdom2.Element("functionlabels").addContent(new org.jdom2.Element(RosterEntry.FUNCTION_LABEL)
                .setAttribute("num", "5").setAttribute("lockable", "true").setAttribute("roles", "BRAKE COUPLING")
                .addContent("Brake")));
        RosterEntry r = entry(e);
        Assertions.assertEquals(EnumSet.of(FunctionRole.BRAKE), r.getFunctionRoles(5), "the role not known isn't taken for another");
        JUnitAppender.assertWarnMessage("Function role COUPLING is not known to this version of JMRI, so it is left out");
    }

    @Test
    public void testFunctionRolesMatchTheSchema(@org.junit.jupiter.api.io.TempDir File dir)
            throws IOException, JDOMException {
        RosterEntry r = entry(locomotive("schema"));
        r.setFunctionLabel(4, "Brake");
        r.setFunctionRoles(4, EnumSet.of(FunctionRole.BRAKE, FunctionRole.MOMENTUM_OFF, FunctionRole.SHUNTING));
        r.setFunctionRoles(9, EnumSet.of(FunctionRole.DRIVE_HOLD, FunctionRole.LOAD, FunctionRole.SOUND_ON));
        // as LocoFile.writeFile writes a roster file
        org.jdom2.Element root = new org.jdom2.Element("locomotive-config");
        root.setAttribute("noNamespaceSchemaLocation",
                "http://jmri.org/xml/schema/locomotive-config" + Roster.schemaVersion + ".xsd",
                org.jdom2.Namespace.getNamespace("xsi", "http://www.w3.org/2001/XMLSchema-instance"));
        org.jdom2.Document doc = jmri.jmrit.XmlFile.newDocument(root);
        root.addContent(r.store());
        File file = new File(dir, "schema.xml");
        jmri.jmrit.XmlFile xf = new jmri.jmrit.XmlFile() {};
        xf.writeXML(file, doc);
        jmri.jmrit.XmlFile.Validate was = jmri.jmrit.XmlFile.getDefaultValidate();
        jmri.jmrit.XmlFile.setDefaultValidate(jmri.jmrit.XmlFile.Validate.CheckDtdThenSchema);
        try {
            Assertions.assertNotNull(new jmri.jmrit.XmlFile() {}.rootFromFile(file), "valid against locomotive-config.xsd");

            // and the schema does check the roles
            java.nio.file.Path path = file.toPath();
            String text = new String(java.nio.file.Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8);
            Assertions.assertTrue(text.contains("roles=\"MOMENTUM_OFF BRAKE\""), text);
            java.nio.file.Files.write(path, text.replace("roles=\"MOMENTUM_OFF BRAKE\"", "roles=\"COUPLING BRAKE\"")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Assertions.assertThrows(JDOMException.class, () -> new jmri.jmrit.XmlFile() {}.rootFromFile(file),
                    "a role not in the schema is refused");
        } finally {
            jmri.jmrit.XmlFile.setDefaultValidate(was);
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        jmri.util.JUnitUtil.resetProfileManager();
        InstanceManager.setDefault(RosterConfigManager.class, new RosterConfigManager());
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
