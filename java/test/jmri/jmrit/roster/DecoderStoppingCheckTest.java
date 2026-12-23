package jmri.jmrit.roster;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import jmri.util.FileUtil;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * What a roster entry's decoder settings mean for starting and stopping.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class DecoderStoppingCheckTest {

    @Test
    public void testEsuLokSound5() throws IOException {
        RosterEntry re = makeEntry("esu", "ESU LokSound 5", "LokSound 5",
                cv(3, 40, "READ") + cv(4, 40, "READ") + cv(27, 0x80, "READ") + cv(254, 60, "READ")
                + cv(255, 50, "READ") + cv(124, 0x04, "READ") + cv(252, 46, "READ"),
                item(DecoderStoppingCheck.ESU_START_DELAY) + item(DecoderStoppingCheck.ESU_START_DELAY_TIME)
                + item(DecoderStoppingCheck.ESU_CONSTANT_BRAKE) + item(DecoderStoppingCheck.ESU_CONSTANT_BRAKE_FORWARD)
                + item(DecoderStoppingCheck.ESU_CONSTANT_BRAKE_REVERSE));
        List<String> found = DecoderStoppingCheck.check(re);
        String all = String.join("\n", found);
        // 40 x 0.25 s
        assertThat(all).contains(Bundle.getMessage("CheckMomentum", 40, 40, String.format("%.1f", 10.0f),
                String.format("%.1f", 10.0f), Bundle.getMessage("CheckUnitsMaker", 0.25f)));
        assertThat(all).contains(Bundle.getMessage("CheckEsuStartDelay"));
        assertThat(all).contains(Bundle.getMessage("CheckEsuStartDelayTime", String.format("%.1f", 46 * 0.06535f)));
        assertThat(all).contains(Bundle.getMessage("CheckEsuConstantBrake", 60, 50));
        assertThat(all).contains(Bundle.getMessage("CheckProfileNone"));
        assertThat(all).doesNotContain(Bundle.getMessage("CheckNotRead", "3"));
    }

    @Test
    public void testZimoAndValuesNotRead() throws IOException {
        RosterEntry re = makeEntry("zimo", "MS Sound (version 5+)", "MS450",
                cv(3, 10, "FROMFILE") + cv(4, 20, "UNKNOWN") + cv(140, 2, "READ") + cv(141, 100, "READ")
                + cv(273, 15, "READ") + cv(23, 5, "READ"),
                item(DecoderStoppingCheck.ZIMO_DISTANCE_STOPPING) + item(DecoderStoppingCheck.ZIMO_DISTANCE)
                + item(DecoderStoppingCheck.ZIMO_START_DELAY));
        String all = String.join("\n", DecoderStoppingCheck.check(re));
        // ZIMO's units: 10 x 0.9 s
        assertThat(all).contains(Bundle.getMessage("CheckMomentum", 10, 20, String.format("%.1f", 9.0f),
                String.format("%.1f", 18.0f), Bundle.getMessage("CheckUnitsMaker",
                        DecoderMomentumUnits.ZIMO_SECONDS_PER_UNIT)));
        assertThat(all).contains(Bundle.getMessage("CheckZimoDistanceStopping", 2, 100));
        assertThat(all).contains(Bundle.getMessage("CheckZimoStartDelay", String.format("%.1f", 1.5f)));
        assertThat(all).contains(Bundle.getMessage("CheckConsistMomentum", 5, 0));
        assertThat(all).contains(Bundle.getMessage("CheckNotRead", "3, 4"));
    }

    @Test
    public void testSameCvOnAnotherDecoderIsNotMisread() throws IOException {
        // CV27 bit 7 and CV140 mean other things on other decoders: without the
        // definition's item names they are not reported
        RosterEntry re = makeEntry("other", "Tsunami2 Diesel", "TSU-2200",
                cv(3, 0, "READ") + cv(4, 0, "READ") + cv(27, 0x80, "READ") + cv(140, 2, "READ")
                + cv(124, 0x04, "READ"), "");
        String all = String.join("\n", DecoderStoppingCheck.check(re));
        assertThat(all).doesNotContain(Bundle.getMessage("CheckEsuConstantBrake", 0, 0));
        assertThat(all).doesNotContain(Bundle.getMessage("CheckZimoDistanceStopping", 2, 0));
        assertThat(all).doesNotContain(Bundle.getMessage("CheckEsuStartDelay"));
    }

    @Test
    public void testNoValues() throws IOException {
        RosterEntry re = makeEntry("empty", "", "", "", "");
        List<String> found = DecoderStoppingCheck.check(re);
        assertThat(found).contains(Bundle.getMessage("CheckNoValues"));
    }

    @Test
    public void testRolesListed() throws IOException {
        RosterEntry re = makeEntry("roles", "", "", cv(3, 0, "READ"), "");
        assertThat(DecoderStoppingCheck.check(re)).contains(Bundle.getMessage("CheckNoRoles"));
        re.setFunctionRoles(4, java.util.EnumSet.of(FunctionRole.MOMENTUM_OFF));
        re.setFunctionRoles(7, java.util.EnumSet.of(FunctionRole.BRAKE));
        assertThat(DecoderStoppingCheck.check(re)).contains(Bundle.getMessage("CheckRoles",
                Bundle.getMessage("CheckRole", 4, FunctionRole.MOMENTUM_OFF) + ", "
                + Bundle.getMessage("CheckRole", 7, FunctionRole.BRAKE)));
    }

    @Test
    public void testZimoBrakeKeyWithoutRole() throws IOException {
        RosterEntry re = makeEntry("zimobrake", "MS Sound (version 5+)", "MS450",
                cv(3, 0, "READ") + cv(309, 7, "READ"), item("Brake key"));
        assertThat(DecoderStoppingCheck.check(re)).contains(Bundle.getMessage("CheckBrakeKeyNoRole", 7));
        re.setFunctionRoles(7, java.util.EnumSet.of(FunctionRole.BRAKE));
        assertThat(DecoderStoppingCheck.check(re)).doesNotContain(Bundle.getMessage("CheckBrakeKeyNoRole", 7));
    }

    @Test
    public void testBrakeKeyNotSetIsNotReported() throws IOException {
        // CV309 0: no brake key; and the CV means something else without the item name
        RosterEntry zimo = makeEntry("zimonone", "MS Sound (version 5+)", "MS450",
                cv(3, 0, "READ") + cv(309, 0, "READ"), item("Brake Key"));
        RosterEntry other = makeEntry("other309", "Other", "Other", cv(3, 0, "READ") + cv(309, 7, "READ"), "");
        assertThat(String.join("\n", DecoderStoppingCheck.check(zimo))).doesNotContain("CV309");
        assertThat(String.join("\n", DecoderStoppingCheck.check(other))).doesNotContain("CV309");
    }

    private static String cv(int name, int value, String state) {
        return "<CVvalue name=\"" + name + "\" value=\"" + value + "\" state=\"" + state + "\"/>";
    }

    private static String item(String item) {
        return "<varValue item=\"" + item + "\" value=\"0\" state=\"READ\"/>";
    }

    // write a roster file with the given values and add its entry to the roster
    private static RosterEntry makeEntry(String id, String family, String model, String cvValues, String varValues)
            throws IOException {
        String fileName = id + ".xml";
        File dir = new File(Roster.getDefault().getRosterFilesLocation());
        FileUtil.createDirectory(dir);
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<locomotive-config>\n"
                + "  <locomotive id=\"" + id + "\" fileName=\"" + fileName + "\" dccAddress=\"3\">\n"
                + "    <values><decoderDef>" + varValues + "</decoderDef>" + cvValues + "</values>\n"
                + "  </locomotive>\n"
                + "</locomotive-config>\n";
        Files.write(new File(dir, fileName).toPath(), xml.getBytes(StandardCharsets.UTF_8));
        RosterEntry re = new RosterEntry(fileName);
        re.setId(id);
        re.setDecoderFamily(family);
        re.setDecoderModel(model);
        Roster.getDefault().addEntry(re);
        return re;
    }

    @BeforeEach
    public void setUp(@TempDir File tempDir) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new jmri.profile.NullProfile(tempDir));
        JUnitUtil.initRosterConfigManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
