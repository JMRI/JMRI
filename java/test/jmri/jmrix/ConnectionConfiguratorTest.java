package jmri.jmrix;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jmri.InstanceManager;
import jmri.SystemConnectionMemo;
import jmri.jmrix.ConnectionConfigurator.ConnectionType;
import jmri.jmrix.ConnectionConfigurator.InvalidValueException;
import jmri.jmrix.ConnectionConfigurator.Parameter;
import jmri.jmrix.ConnectionConfigurator.ParameterType;
import jmri.jmrix.swing.ComponentFactory;
import jmri.profile.NullProfile;
import jmri.profile.ProfileManager;
import jmri.profile.ProfileUtils;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Tests for {@link ConnectionConfigurator}.
 *
 * @author Alix ANNERAUD Copyright (C) 2026
 */
public class ConnectionConfiguratorTest {

    private static final String DIGITRAX = "Digitrax";
    private static final String TCP = "jmri.jmrix.loconet.loconetovertcp.ConnectionConfig";
    private static final String USB = "jmri.jmrix.loconet.locobufferusb.ConnectionConfig";
    private static final String NAMESPACE = "http://jmri.org/xml/schema/auxiliary-configuration/connections-2-9-6.xsd";

    private ConnectionConfigurator configurator;

    @Test
    public void testGetConnectionTypes() {
        ConnectionType type = configurator.getConnectionType(TCP, DIGITRAX);
        assertThat(type).isNotNull();
        assertThat(type.getManufacturer()).isEqualTo(DIGITRAX);
        assertThat(configurator.getName(type)).isEqualTo(new jmri.jmrix.loconet.loconetovertcp.ConnectionConfig().name());
        assertThat(configurator.getConnectionTypes())
                .anyMatch(t -> t.getClassName().equals(TCP) && t.getManufacturer().equals(DIGITRAX));
        assertThat(configurator.getConnectionType(TCP, "Not a manufacturer")).isNull();
        assertThat(configurator.getConnectionType("not.a.Class", null)).isNull();
    }

    @Test
    public void testGetParametersOfType() throws InvalidValueException {
        int memos = InstanceManager.getList(SystemConnectionMemo.class).size();
        int factories = InstanceManager.getList(ComponentFactory.class).size();

        List<Parameter> parameters = configurator.getParameters(type(TCP));

        assertThat(parameters.get(0).getName()).isEqualTo(ConnectionConfigurator.HOST);
        assertThat(parameters.get(0).getType()).isEqualTo(ParameterType.TEXT);
        assertThat(parameters.get(0).isOption()).isFalse();
        assertThat(parameters.get(1).getName()).isEqualTo(ConnectionConfigurator.NETWORK_PORT);
        assertThat(parameters.get(1).getType()).isEqualTo(ParameterType.INTEGER);
        assertThat(parameters.get(1).getValue()).isEqualTo("1234");
        assertThat(parameters.get(1).getDisplayName()).doesNotEndWith(":");
        Parameter option = parameters.stream().filter(Parameter::isOption).findFirst().orElseThrow();
        assertThat(option.getType()).isEqualTo(ParameterType.CHOICE);
        assertThat(option.getChoices()).contains(option.getValue());
        // the port adapter made to read the parameters is gone
        assertThat(InstanceManager.getList(SystemConnectionMemo.class)).hasSize(memos);
        assertThat(InstanceManager.getList(ComponentFactory.class)).hasSize(factories);

        List<Parameter> serial = configurator.getParameters(type(USB));
        assertThat(serial.get(0).getName()).isEqualTo(ConnectionConfigurator.SERIAL_PORT);
        assertThat(serial.get(0).getType()).isEqualTo(ParameterType.CHOICE);
        assertThat(serial.get(1).getName()).isEqualTo(ConnectionConfigurator.BAUD_RATE);
        assertThat(serial.get(1).getChoices()).isNotEmpty();

        ConnectionType usbType = configurator.getConnectionType("jmri.jmrix.anyma.AnymaDMX_ConnectionConfig", null);
        assertThat(usbType).isNotNull();
        List<Parameter> usb = configurator.getParameters(usbType);
        assertThat(usb.get(0).getName()).isEqualTo(ConnectionConfigurator.USB_PORT);
        assertThat(usb.get(0).getType()).isEqualTo(ParameterType.CHOICE);
    }

    @Test
    public void testCreateChangeRemove() throws InvalidValueException {
        ConnectionConfigManager manager = InstanceManager.getDefault(ConnectionConfigManager.class);
        assertThat(configurator.isRestartRequired()).isFalse();

        Map<String, String> values = new HashMap<>();
        values.put(ConnectionConfigurator.HOST, "192.168.0.10");
        values.put(ConnectionConfigurator.NETWORK_PORT, "1235");
        ConnectionConfig config = configurator.create(type(TCP), "Test LocoNet", "L5", values);

        assertThat(manager.getConnections()).contains(config);
        assertThat(configurator.getConnection("Test LocoNet")).isSameAs(config);
        assertThat(config.getManufacturer()).isEqualTo(DIGITRAX);
        assertThat(config.getAdapter().getSystemConnectionMemo().getSystemPrefix()).isEqualTo("L5");
        NetworkPortAdapter adapter = (NetworkPortAdapter) config.getAdapter();
        assertThat(adapter.getHostName()).isEqualTo("192.168.0.10");
        assertThat(adapter.getPort()).isEqualTo(1235);
        assertThat(configurator.isRestartRequired()).isTrue();
        assertThat(profileText()).contains("Test LocoNet").contains("192.168.0.10");

        values.clear();
        values.put(ConnectionConfigurator.NETWORK_PORT, "1300");
        configurator.change(config, "Renamed LocoNet", null, values);
        assertThat(adapter.getPort()).isEqualTo(1300);
        assertThat(adapter.getHostName()).isEqualTo("192.168.0.10");
        assertThat(config.getConnectionName()).isEqualTo("Renamed LocoNet");
        assertThat(profileText()).contains("Renamed LocoNet").doesNotContain("Test LocoNet");

        configurator.remove(config);
        assertThat(manager.getConnections()).doesNotContain(config);
        assertThat(configurator.getConnection("Renamed LocoNet")).isNull();
        assertThat(profileText()).doesNotContain("Renamed LocoNet");
    }

    @Test
    public void testRunningConnection() throws InvalidValueException {
        // a connection that JMRI loaded at start, not one that this class created
        jmri.jmrix.loconet.loconetovertcp.ConnectionConfig config = new jmri.jmrix.loconet.loconetovertcp.ConnectionConfig();
        config.setManufacturer(DIGITRAX);
        config.register();
        SystemConnectionMemo memo = config.getAdapter().getSystemConnectionMemo();
        String prefix = memo.getSystemPrefix();

        InvalidValueException ex = assertThrows(InvalidValueException.class,
                () -> configurator.change(config, null, "L9", Map.of()));
        assertThat(ex.getMessage()).contains("running connection");
        assertThat(memo.getSystemPrefix()).isEqualTo(prefix);
        configurator.change(config, "Running LocoNet", prefix, Map.of(ConnectionConfigurator.NETWORK_PORT, "1300"));
        assertThat(memo.getUserName()).isEqualTo("Running LocoNet");

        configurator.remove(config);
        assertThat(InstanceManager.getDefault(ConnectionConfigManager.class).getConnections()).doesNotContain(config);
        // the running connection keeps its port adapter and memo until JMRI stops
        assertThat(config.getAdapter()).isNotNull();
        assertThat(config.getAdapter().getSystemConnectionMemo()).isSameAs(memo);
        memo.dispose();

        // a disabled connection never ran, thus its prefix can change
        jmri.jmrix.loconet.loconetovertcp.ConnectionConfig disabled = new jmri.jmrix.loconet.loconetovertcp.ConnectionConfig();
        disabled.setManufacturer(DIGITRAX);
        disabled.register();
        disabled.setDisabled(true);
        configurator.change(disabled, null, "L9", Map.of());
        assertThat(disabled.getAdapter().getSystemConnectionMemo().getSystemPrefix()).isEqualTo("L9");
        SystemConnectionMemo disabledMemo = disabled.getAdapter().getSystemConnectionMemo();
        configurator.remove(disabled);
        disabledMemo.dispose();
    }

    @Test
    public void testInternalTypeKeepsDefaultMemo() throws InvalidValueException {
        // the internal memo stores itself as the default of its class
        jmri.jmrix.internal.InternalSystemConnectionMemo internal
                = InstanceManager.getDefault(jmri.jmrix.internal.InternalSystemConnectionMemo.class);
        ConnectionType type = configurator.getConnectionType("jmri.jmrix.internal.ConnectionConfig", null);
        assertThat(type).isNotNull();
        configurator.getParameters(type);
        assertThat(configurator.getName(type)).isNotNull();
        assertThat(InstanceManager.getDefault(jmri.jmrix.internal.InternalSystemConnectionMemo.class))
                .isSameAs(internal);
        // a failed create and the removal of a created connection also keep it
        assertThrows(InvalidValueException.class, () -> configurator.create(type, " ", null, Map.of()));
        assertThat(InstanceManager.getDefault(jmri.jmrix.internal.InternalSystemConnectionMemo.class))
                .isSameAs(internal);
        ConnectionConfig created = configurator.create(type, "Second internal", null, Map.of());
        configurator.remove(created);
        assertThat(InstanceManager.getDefault(jmri.jmrix.internal.InternalSystemConnectionMemo.class))
                .isSameAs(internal);
    }

    @Test
    public void testCreateKeepsAdapter() throws InvalidValueException {
        // the setInstance() of this type creates a new adapter at each call
        ConnectionType type = configurator.getConnectionType("jmri.jmrix.zimo.mx1.ConnectionConfig",
                jmri.jmrix.zimo.Mx1ConnectionTypeList.ZIMO);
        assertThat(type).isNotNull();
        ConnectionConfig config = configurator.create(type, "Zimo test", "Z5", Map.of());
        assertThat(config.getConnectionName()).isEqualTo("Zimo test");
        assertThat(config.getAdapter().getSystemConnectionMemo().getSystemPrefix()).isEqualTo("Z5");
        assertThat(profileText()).contains("Zimo test");
        configurator.remove(config);
        // MX-1 is a serial type without a port. On a computer without serial
        // ports, AbstractSerialConnectionConfigXml.store() logs this error
        // when it saves the connection, as it does from the preferences window.
        JUnitAppender.suppressErrorMessage("No usable ports returned");
        JUnitAppender.suppressErrorMessage("No usable ports returned");
    }

    @Test
    public void testDefaultPrefixIsFree() throws InvalidValueException {
        ConnectionConfig first = configurator.create(type(TCP), null, null, new HashMap<>());
        ConnectionConfig second = configurator.create(type(TCP), null, null, new HashMap<>());
        assertThat(second.getConnectionName()).isNotEqualTo(first.getConnectionName());
        String firstPrefix = first.getAdapter().getSystemConnectionMemo().getSystemPrefix();
        String firstName = first.getConnectionName();
        assertThat(second.getAdapter().getSystemConnectionMemo().getSystemPrefix()).isNotEqualTo(firstPrefix);
        // the default prefix and name of a new adapter are the ones of the first connection
        assertInvalid(TCP, "Third", firstPrefix, Map.of(), "is already in use");
        assertInvalid(TCP, firstName, "L8", Map.of(), "is already in use");
        configurator.remove(first);
        configurator.remove(second);
    }

    @Test
    public void testInvalidValues() throws InvalidValueException {
        ConnectionConfigManager manager = InstanceManager.getDefault(ConnectionConfigManager.class);
        ConnectionConfig existing = configurator.create(type(TCP), "Existing", "L7", new HashMap<>());
        int count = manager.getConnections().length;
        int memos = InstanceManager.getList(SystemConnectionMemo.class).size();
        int factories = InstanceManager.getList(ComponentFactory.class).size();

        assertInvalid(TCP, "Other", "L7", Map.of(), "is already in use");
        assertInvalid(TCP, "Existing", "L8", Map.of(), "is already in use");
        assertInvalid(TCP, "Other", "7L", Map.of(), "not valid");
        assertInvalid(TCP, " ", "L8", Map.of(), "not valid");
        assertInvalid(TCP, "Line\nfeed", "L8", Map.of(), "not valid");
        assertInvalid(TCP, "Other", "L8", Map.of("notAParameter", "1"), "not known");
        assertInvalid(TCP, "Other", "L8", Map.of(ConnectionConfigurator.NETWORK_PORT, "70000"), "not valid");
        assertInvalid(TCP, "Other", "L8", Map.of(ConnectionConfigurator.NETWORK_PORT, "port"), "not valid");
        assertInvalid(TCP, "Other", "L8", Map.of(ConnectionConfigurator.HOST, "bad host"), "not valid");
        assertInvalid(TCP, "Other", "L8", Map.of(ConnectionConfigurator.HOST, "x".repeat(300)), "not valid");
        String option = configurator.getParameters(existing).stream()
                .filter(p -> p.getType() == ParameterType.CHOICE).findFirst().orElseThrow().getName();
        assertInvalid(TCP, "Other", "L8", Map.of(option, "not a choice"), "not allowed");
        assertInvalid(USB, "Other", "L8", Map.of(ConnectionConfigurator.SERIAL_PORT, "/dev/not-a-port"),
                "not allowed");
        assertInvalid(USB, "Other", "L8", Map.of(ConnectionConfigurator.BAUD_RATE, "1"), "not allowed");
        // a serial value is not known for a network connection
        assertInvalid(TCP, "Other", "L8", Map.of(ConnectionConfigurator.SERIAL_PORT, "COM1"), "not known");
        assertThat(manager.getConnections()).hasSize(count);
        // a failed create leaves no port adapter behind
        assertThat(InstanceManager.getList(SystemConnectionMemo.class)).hasSize(memos);
        assertThat(InstanceManager.getList(ComponentFactory.class)).hasSize(factories);

        InvalidValueException ex = assertThrows(InvalidValueException.class,
                () -> configurator.change(existing, null, "L9", Map.of(ConnectionConfigurator.NETWORK_PORT, "0")));
        assertThat(ex.getMessage(java.util.Locale.ENGLISH)).contains("not valid");
        // nothing changed
        assertThat(existing.getAdapter().getSystemConnectionMemo().getSystemPrefix()).isEqualTo("L7");
        configurator.remove(existing);
    }

    private void assertInvalid(String className, String userName, String prefix, Map<String, String> values,
            String message) {
        InvalidValueException ex = assertThrows(InvalidValueException.class,
                () -> configurator.create(type(className), userName, prefix, values));
        assertThat(ex.getMessage()).contains(message);
    }

    private ConnectionType type(String className) {
        ConnectionType type = configurator.getConnectionType(className, DIGITRAX);
        assertThat(type).isNotNull();
        return type;
    }

    /**
     * Get the user name and address of each connection in the saved shared
     * configuration of the active profile.
     */
    private String profileText() {
        Element connections = ProfileUtils.getAuxiliaryConfiguration(ProfileManager.getDefault().getActiveProfile())
                .getConfigurationFragment(ConnectionConfigManager.CONNECTIONS, NAMESPACE, true);
        StringBuilder text = new StringBuilder();
        NodeList list = connections.getElementsByTagName(ConnectionConfigManager.CONNECTION);
        for (int i = 0; i < list.getLength(); i++) {
            Element connection = (Element) list.item(i);
            text.append(connection.getAttribute("userName")).append(' ')
                    .append(connection.getAttribute("address")).append('\n');
        }
        return text.toString();
    }

    @BeforeEach
    public void setUp(@TempDir File folder) throws IOException {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager(new NullProfile("ConnectionConfiguratorTest", "12345678", folder));
        JUnitUtil.initConfigureManager();
        JUnitUtil.initConnectionConfigManager();
        JUnitUtil.initDefaultUserMessagePreferences();
        configurator = new ConnectionConfigurator();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
