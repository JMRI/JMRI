package jmri.jmrix;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.ConfigureManager;
import jmri.InstanceManager;
import jmri.InstanceManagerAutoDefault;
import jmri.SystemConnectionMemo;
import jmri.profile.Profile;
import jmri.profile.ProfileManager;
import jmri.util.ThreadingUtil;

/**
 * Create, change and remove connection configurations without the Swing
 * preferences panel. This class does the same steps as
 * {@link JmrixConfigPane}: it creates the {@link ConnectionConfig} and its
 * {@link PortAdapter}, sets the values, and saves the connections to the
 * active profile with {@link ConnectionConfigManager}.
 * <p>
 * A change does not open or close a connection. JMRI applies the saved
 * configuration when it starts again. Thus after a change,
 * {@link #isRestartRequired()} returns true. See
 * {@link #change(ConnectionConfig, String, String, Map)} for the values that
 * apply at once.
 * <p>
 * The values of a connection, by parameter name, are:
 * <ul>
 * <li>{@value #SERIAL_PORT} and {@value #BAUD_RATE} for a connection that
 * extends {@link AbstractSerialConnectionConfig};</li>
 * <li>{@value #HOST} and {@value #NETWORK_PORT} for a connection that extends
 * {@link AbstractNetworkConnectionConfig};</li>
 * <li>{@value #USB_PORT} for a connection that extends
 * {@link AbstractUsbConnectionConfig};</li>
 * <li>the options of the port adapter, see {@link PortAdapter#getOptions()},
 * for all connections.</li>
 * </ul>
 * The methods that create objects of a connection type or change a
 * connection run on the GUI thread, as the preferences panel does.
 *
 * @author Alix ANNERAUD Copyright (C) 2026
 * @since 5.19.2
 */
public class ConnectionConfigurator implements InstanceManagerAutoDefault {

    /** The serial port of a serial connection: {@value}. */
    public static final String SERIAL_PORT = "serialPort"; // NOI18N
    /** The baud rate of a serial connection, as a number: {@value}. */
    public static final String BAUD_RATE = "baudRate"; // NOI18N
    /** The USB port of a USB connection: {@value}. */
    public static final String USB_PORT = "usbPort"; // NOI18N
    /** The host name or address of a network connection: {@value}. */
    public static final String HOST = "host"; // NOI18N
    /** The TCP port of a network connection: {@value}. */
    public static final String NETWORK_PORT = "networkPort"; // NOI18N

    /**
     * The format of the prefix field of the preferences panel, with at most 7
     * digits.
     */
    private static final Pattern PREFIX = Pattern.compile("[A-Za-z]\\d{0,7}"); // NOI18N
    private static final Pattern HOST_NAME = Pattern.compile("[A-Za-z0-9._:%\\-\\[\\]]{1,253}"); // NOI18N
    private static final int MAX_TEXT_LENGTH = 256;

    private final Set<ConnectionConfig> created = new HashSet<>();
    private final Map<String, String> names = new ConcurrentHashMap<>();
    private boolean restartRequired = false;

    /**
     * The kind of value that a parameter accepts.
     */
    public enum ParameterType {
        /** Free text. */
        TEXT,
        /** Free text that is secret. The current value is never given. */
        PASSWORD,
        /** One of the choices. */
        CHOICE,
        /** An integer, one of the choices if there are choices. */
        INTEGER
    }

    /**
     * A connection type: a class that implements {@link ConnectionConfig}, for
     * one manufacturer.
     */
    public static final class ConnectionType {

        private final String className;
        private final String manufacturer;

        ConnectionType(@Nonnull String className, @Nonnull String manufacturer) {
            this.className = className;
            this.manufacturer = manufacturer;
        }

        /** @return the class name, which identifies the type */
        @Nonnull
        public String getClassName() {
            return className;
        }

        /** @return the manufacturer */
        @Nonnull
        public String getManufacturer() {
            return manufacturer;
        }

    }

    /**
     * A value that a client can set on a connection.
     */
    public static final class Parameter {

        private final String name;
        private final String displayName;
        private final ParameterType type;
        private final List<String> choices;
        private final String value;
        private final boolean advanced;
        private final boolean option;

        Parameter(@Nonnull String name, @CheckForNull String displayName, @Nonnull ParameterType type,
                @Nonnull List<String> choices, @CheckForNull String value, boolean advanced, boolean option) {
            this.name = name;
            // labels of the preferences panel end with a colon
            this.displayName = displayName != null ? displayName.replaceAll("\\s*:\\s*$", "") : name; // NOI18N
            this.type = type;
            this.choices = Collections.unmodifiableList(choices);
            this.value = type == ParameterType.PASSWORD ? null : value;
            this.advanced = advanced;
            this.option = option;
        }

        /** @return the name that identifies the parameter */
        @Nonnull
        public String getName() {
            return name;
        }

        /** @return the name for a user, in the language of the JMRI server */
        @Nonnull
        public String getDisplayName() {
            return displayName;
        }

        /** @return the kind of value */
        @Nonnull
        public ParameterType getType() {
            return type;
        }

        /**
         * @return the allowed values; a {@link ParameterType#CHOICE} must be
         *         one of them, an {@link ParameterType#INTEGER} must be one of
         *         them if the list is not empty
         */
        @Nonnull
        public List<String> getChoices() {
            return choices;
        }

        /** @return the current value; always null for a password */
        @CheckForNull
        public String getValue() {
            return value;
        }

        /** @return true if the preferences panel shows it as an additional setting */
        public boolean isAdvanced() {
            return advanced;
        }

        /** @return true for an option of the port adapter */
        public boolean isOption() {
            return option;
        }
    }

    /**
     * Thrown if a value is not valid. The message is localized with
     * {@link #getMessage(Locale)}.
     */
    public static class InvalidValueException extends Exception {

        private final String key;
        private final transient Object[] arguments;

        InvalidValueException(@Nonnull String key, Object... arguments) {
            super(Bundle.getMessage(Locale.ENGLISH, key, arguments));
            this.key = key;
            this.arguments = arguments.clone();
        }

        /**
         * @param locale the locale for the message
         * @return the localized message
         */
        public String getMessage(@Nonnull Locale locale) {
            return Bundle.getMessage(locale, key, arguments);
        }
    }

    /**
     * Get all connection types of all manufacturers. This method does not
     * create objects of the types.
     *
     * @return the connection types
     */
    @Nonnull
    public List<ConnectionType> getConnectionTypes() {
        ConnectionConfigManager manager = InstanceManager.getDefault(ConnectionConfigManager.class);
        List<ConnectionType> types = new ArrayList<>();
        for (String manufacturer : manager.getConnectionManufacturers()) {
            for (String className : manager.getConnectionTypes(manufacturer)) {
                types.add(new ConnectionType(className, manufacturer));
            }
        }
        return types;
    }

    /**
     * Get the name of a connection type, as the preferences panel shows it.
     * <p>
     * Only an object of the type knows its name, thus this method creates an
     * object of the type, as the preferences panel does when the user selects
     * a manufacturer. If the object creates a port adapter, this method
     * disposes of the {@link SystemConnectionMemo} of the adapter.
     *
     * @param type the connection type
     * @return the name or null if the type cannot be created
     */
    @CheckForNull
    public String getName(@Nonnull ConnectionType type) {
        String className = type.getClassName();
        String name = names.get(className);
        if (name == null) {
            // do not hold a lock while waiting for the GUI thread
            name = ThreadingUtil.runOnGUIwithReturn(() -> {
                try {
                    ConnectionConfig config = instantiate(className);
                    if (config.getAdapter() != null) {
                        disposeMemo(config.getAdapter().getSystemConnectionMemo(), className);
                    }
                    return config.name();
                } catch (ReflectiveOperationException | RuntimeException ex) {
                    log.debug("Connection type {} is not available", className, ex);
                    return null;
                }
            });
            if (name != null) {
                names.put(className, name);
            }
        }
        return name;
    }

    /**
     * Get a connection type by class name and manufacturer.
     *
     * @param className    the class name
     * @param manufacturer the manufacturer or null for any manufacturer
     * @return the first connection type that matches or null
     */
    @CheckForNull
    public ConnectionType getConnectionType(@Nonnull String className, @CheckForNull String manufacturer) {
        return getConnectionTypes().stream()
                .filter(type -> type.getClassName().equals(className))
                .filter(type -> manufacturer == null || type.getManufacturer().equals(manufacturer))
                .findFirst().orElse(null);
    }

    /**
     * Get the parameters of a connection type with their default values.
     * <p>
     * The port adapter defines the parameters, thus this method creates a port
     * adapter and disposes of its {@link SystemConnectionMemo} after use.
     *
     * @param type the connection type
     * @return the parameters
     * @throws InvalidValueException if the type cannot be created
     */
    @Nonnull
    public List<Parameter> getParameters(@Nonnull ConnectionType type) throws InvalidValueException {
        return onGui(() -> {
            ConnectionConfig config = newConnectionConfig(type);
            try {
                return parameters(config);
            } finally {
                disposeMemo(config.getAdapter().getSystemConnectionMemo(), config.name());
            }
        });
    }

    /**
     * Get the parameters of a connection with their current values.
     *
     * @param config the connection
     * @return the parameters
     */
    @Nonnull
    public List<Parameter> getParameters(@Nonnull ConnectionConfig config) {
        return onGuiUnchecked(() -> parameters(config));
    }

    /**
     * Find a connection by name.
     *
     * @param name the connection name, as returned by
     *             {@link ConnectionConfig#getConnectionName()}
     * @return the connection or null; a connection without a port adapter
     *         is never returned
     */
    @CheckForNull
    public ConnectionConfig getConnection(@Nonnull String name) {
        // the GUI thread changes the list of connections
        return onGuiUnchecked(() -> {
            for (ConnectionConfig config : InstanceManager.getDefault(ConnectionConfigManager.class).getConnections()) {
                if (config.getAdapter() != null && name.equals(config.getConnectionName())) {
                    return config;
                }
            }
            return null;
        });
    }

    /**
     * Create a connection and save it to the active profile.
     *
     * @param type     the connection type
     * @param userName the connection name or null for the default name
     * @param prefix   the system prefix or null for the default prefix
     * @param values   the values to set, by parameter name
     * @return the new connection
     * @throws InvalidValueException if a value is not valid; nothing is changed
     */
    @Nonnull
    public ConnectionConfig create(@Nonnull ConnectionType type, @CheckForNull String userName,
            @CheckForNull String prefix, @Nonnull Map<String, String> values)
            throws InvalidValueException {
        return onGui(() -> {
            ConnectionConfig config = newConnectionConfig(type);
            try {
                String validPrefix = prefix != null ? prefix : freePrefix(config);
                String validUserName = userName != null ? userName : freeUserName(config);
                validate(config, validUserName, validPrefix, values);
                apply(config, validUserName, validPrefix, values);
            } catch (InvalidValueException | RuntimeException ex) {
                disposeMemo(config.getAdapter().getSystemConnectionMemo(), config.name());
                throw ex;
            }
            // the steps of AbstractConnectionConfig.register() without
            // setInstance(), which can replace the configured adapter
            InstanceManager.getDefault(ConfigureManager.class).registerPref(config);
            InstanceManager.getDefault(ConnectionConfigManager.class).add(config);
            created.add(config);
            save();
            return config;
        });
    }

    /**
     * Change a connection and save it to the active profile. Values that are
     * not given do not change.
     * <p>
     * As in the preferences panel, the values go to the port adapter and the
     * {@link SystemConnectionMemo} of the connection. A new user name is in
     * use at once. The other values apply when the connection opens, thus
     * when JMRI starts again; a network connection that reconnects after a
     * lost link uses a new host and port at once. The system prefix of a connection that runs
     * cannot change, because the running managers use it. The prefix of a
     * disabled connection can change.
     *
     * @param config   the connection
     * @param userName the new connection name or null
     * @param prefix   the new system prefix or null
     * @param values   the values to set, by parameter name
     * @throws InvalidValueException if a value is not valid; nothing is changed
     */
    public void change(@Nonnull ConnectionConfig config, @CheckForNull String userName,
            @CheckForNull String prefix, @Nonnull Map<String, String> values)
            throws InvalidValueException {
        onGui(() -> {
            checkConfigured(config);
            // a disabled connection never ran, thus its prefix can change
            if (prefix != null && !created.contains(config) && !config.getDisabled()
                    && !prefix.equals(config.getAdapter().getSystemConnectionMemo().getSystemPrefix())) {
                throw new InvalidValueException("ErrorPrefixOfRunningConnection", prefix);
            }
            validate(config, userName, prefix, values);
            apply(config, userName, prefix, values);
            save();
            return null;
        });
    }

    /**
     * Remove a connection and save the connections to the active profile. A
     * running connection continues to run until JMRI stops: this method does
     * not dispose of its port adapter or its {@link SystemConnectionMemo}.
     * Thus its name and system prefix stay in use until JMRI starts again.
     * The Start Up actions of the connection stay in the profile; the
     * preferences window can remove or move them.
     *
     * @param config the connection
     * @throws InvalidValueException if the connection was already removed
     */
    public void remove(@Nonnull ConnectionConfig config) throws InvalidValueException {
        onGui(() -> {
            checkConfigured(config);
            if (created.remove(config)) {
                // the connection never ran: dispose of its adapter and memo
                SystemConnectionMemo memo = config.getAdapter().getSystemConnectionMemo();
                config.dispose();
                if (config.getAdapter() != null) {
                    // this class of connection does not dispose of its adapter
                    disposeMemo(memo, config.name());
                } else {
                    deregisterMemo(memo);
                }
            } else {
                InstanceManager.getDefault(ConnectionConfigManager.class).remove(config);
            }
            InstanceManager.getOptionalDefault(ConfigureManager.class).ifPresent(cm -> cm.deregister(config));
            save();
            return null;
        });
    }

    /**
     * Check, on the GUI thread, that a connection is still configured. Another
     * client can remove it between a lookup and a change.
     */
    private static void checkConfigured(ConnectionConfig config) throws InvalidValueException {
        if (!Arrays.asList(InstanceManager.getDefault(ConnectionConfigManager.class).getConnections()).contains(config)) {
            throw new InvalidValueException("ErrorConnectionRemoved", config.getConnectionName());
        }
    }

    /**
     * Get if a change made with this class needs a restart of JMRI.
     *
     * @return true if a connection was created, changed or removed since JMRI
     *         started
     */
    public synchronized boolean isRestartRequired() {
        return restartRequired;
    }

    private synchronized void save() {
        restartRequired = true;
        Profile profile = ProfileManager.getDefault().getActiveProfile();
        if (profile != null) {
            InstanceManager.getDefault(ConnectionConfigManager.class).savePreferences(profile);
        } else {
            log.error("No active profile, the connections are not saved");
        }
    }

    private static ConnectionConfig instantiate(String className) throws ReflectiveOperationException {
        return (ConnectionConfig) Class.forName(className).getDeclaredConstructor().newInstance();
    }

    private static ConnectionConfig newConnectionConfig(ConnectionType type) throws InvalidValueException {
        ConnectionConfig config;
        try {
            config = instantiate(type.getClassName());
        } catch (ReflectiveOperationException | RuntimeException ex) {
            log.error("Unable to create connection type {}", type.getClassName(), ex);
            throw new InvalidValueException("ErrorConnectionTypeNotCreated", type.getClassName());
        }
        // the serial and network classes create the port adapter in
        // setManufacturer(); some setInstance() methods create a new adapter
        // at each call, thus call setInstance() only if there is no adapter
        config.setManufacturer(type.getManufacturer());
        if (config.getAdapter() == null && config instanceof AbstractConnectionConfig) {
            ((AbstractConnectionConfig) config).setInstance();
            config.setManufacturer(type.getManufacturer());
        }
        if (config.getAdapter() == null) {
            throw new InvalidValueException("ErrorConnectionTypeNotCreated", type.getClassName());
        }
        return config;
    }

    /**
     * Dispose of a memo that never ran. Some memo constructors also store the
     * memo in the InstanceManager under their own class, for example
     * InternalSystemConnectionMemo, and dispose() does not remove it. Then the
     * disposed memo would stay the default of its class, thus remove it under
     * each class of its hierarchy.
     */
    private static void disposeMemo(@CheckForNull SystemConnectionMemo memo, String name) {
        if (memo == null) {
            return;
        }
        try {
            memo.dispose();
        } catch (RuntimeException ex) {
            log.warn("Unable to dispose of the memo of {}", name, ex);
        }
        deregisterMemo(memo);
    }

    @SuppressWarnings("unchecked") // each class of the hierarchy is a type of the memo
    private static void deregisterMemo(@Nonnull SystemConnectionMemo memo) {
        for (Class<?> type = memo.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            InstanceManager.deregister(memo, (Class<Object>) type);
        }
    }

    private static List<Parameter> parameters(ConnectionConfig config) {
        List<Parameter> parameters = new ArrayList<>();
        PortAdapter adapter = config.getAdapter();
        if (config instanceof AbstractSerialConnectionConfig) {
            SerialPortAdapter serial = (SerialPortAdapter) adapter;
            List<String> names = new ArrayList<>(serial.getPortNames());
            parameters.add(new Parameter(SERIAL_PORT, Bundle.getMessage("SerialPortLabel"), ParameterType.CHOICE,
                    names, currentPortName(config, names, serial::getCurrentPortName), false, false));
            int[] baudNumbers = serial.validBaudNumbers();
            if (baudNumbers != null && baudNumbers.length > 0) {
                parameters.add(new Parameter(BAUD_RATE, Bundle.getMessage("BaudRateLabel"), ParameterType.INTEGER,
                        Arrays.stream(baudNumbers).mapToObj(Integer::toString).collect(Collectors.toList()),
                        serial.getCurrentBaudNumber(), false, false));
            }
        } else if (config instanceof AbstractUsbConnectionConfig && adapter instanceof UsbPortAdapter) {
            UsbPortAdapter usb = (UsbPortAdapter) adapter;
            List<String> names = new ArrayList<>(usb.getPortNames());
            parameters.add(new Parameter(USB_PORT, Bundle.getMessage("SerialPortLabel"), ParameterType.CHOICE,
                    names, currentPortName(config, names, usb::getCurrentPortName), false, false));
        } else if (config instanceof AbstractNetworkConnectionConfig) {
            NetworkPortAdapter network = (NetworkPortAdapter) adapter;
            parameters.add(new Parameter(HOST, Bundle.getMessage("HostFieldLabel"), ParameterType.TEXT,
                    new ArrayList<>(), network.getHostName(), false, false));
            parameters.add(new Parameter(NETWORK_PORT, Bundle.getMessage("PortFieldLabel"), ParameterType.INTEGER,
                    new ArrayList<>(), Integer.toString(network.getPort()), false, false));
        }
        for (String option : adapter.getOptions()) {
            ParameterType type = ParameterType.CHOICE;
            if (adapter.isOptionTypePassword(option)) {
                type = ParameterType.PASSWORD;
            } else if (adapter.isOptionTypeText(option)) {
                type = ParameterType.TEXT;
            }
            String[] choices = adapter.getOptionChoices(option);
            parameters.add(new Parameter(option, adapter.getOptionDisplayName(option), type,
                    type == ParameterType.CHOICE && choices != null ? Arrays.asList(choices) : new ArrayList<>(),
                    adapter.getOptionState(option), adapter.isOptionAdvanced(option), true));
        }
        return parameters;
    }

    /**
     * Get the port of a connection. A port adapter that was not saved has no
     * port, and on a computer without ports getCurrentPortName() then logs an
     * error. Thus do not ask it for a new connection when there are no ports.
     */
    @CheckForNull
    private static String currentPortName(ConnectionConfig config, List<String> names, Supplier<String> current) {
        if (names.isEmpty() && !Arrays.asList(InstanceManager.getDefault(ConnectionConfigManager.class)
                .getConnections()).contains(config)) {
            return null;
        }
        return current.get();
    }

    private void validate(ConnectionConfig config, @CheckForNull String userName, @CheckForNull String prefix,
            Map<String, String> values) throws InvalidValueException {
        if (userName != null) {
            checkText(ConnectionConfigManager.USER_NAME, userName, false);
            if (userName.isBlank()) {
                throw new InvalidValueException("ErrorValueNotValid", ConnectionConfigManager.USER_NAME, userName);
            }
            // the memo of a new adapter starts with a default name, which can be in use
            if (!isUserNameFree(userName, config)) {
                throw new InvalidValueException("ErrorUserNameInUse", userName);
            }
        }
        if (prefix != null) {
            if (!PREFIX.matcher(prefix).matches()) {
                throw new InvalidValueException("ErrorValueNotValid", ConnectionConfigManager.SYSTEM_NAME, prefix);
            }
            // the memo of a new adapter starts with a default prefix, which can be in use
            if (!isPrefixFree(prefix, config)) {
                throw new InvalidValueException("ErrorPrefixInUse", prefix);
            }
        }
        List<Parameter> parameters = parameters(config);
        for (Map.Entry<String, String> entry : values.entrySet()) {
            Parameter parameter = parameters.stream()
                    .filter(p -> p.getName().equals(entry.getKey()))
                    .findFirst()
                    .orElseThrow(() -> new InvalidValueException("ErrorParameterNotKnown", entry.getKey()));
            checkValue(parameter, entry.getValue());
        }
    }

    private static void checkValue(Parameter parameter, String value) throws InvalidValueException {
        checkText(parameter.getName(), value, parameter.getType() == ParameterType.PASSWORD);
        String name = parameter.getName();
        if (parameter.getType() == ParameterType.INTEGER) {
            try {
                int number = Integer.parseInt(value);
                if (NETWORK_PORT.equals(name) && (number < 1 || number > 65535)) {
                    throw new InvalidValueException("ErrorValueNotValid", name, value);
                }
            } catch (NumberFormatException ex) {
                throw new InvalidValueException("ErrorValueNotValid", name, value);
            }
        }
        if (HOST.equals(name) && !HOST_NAME.matcher(value).matches()) {
            throw new InvalidValueException("ErrorValueNotValid", name, value);
        }
        // the configured port is valid also when the port is not present now
        boolean isCurrent = (SERIAL_PORT.equals(name) || USB_PORT.equals(name)) && value.equals(parameter.getValue());
        boolean restricted = parameter.getType() == ParameterType.CHOICE || !parameter.getChoices().isEmpty();
        if (restricted && !parameter.getChoices().contains(value) && !isCurrent) {
            throw new InvalidValueException("ErrorValueNotAllowed", name, value, String.join(", ", parameter.getChoices()));
        }
    }

    private static void checkText(String name, String value, boolean secret) throws InvalidValueException {
        if (value.length() > MAX_TEXT_LENGTH || value.chars().anyMatch(Character::isISOControl)) {
            String shown = value.length() > MAX_TEXT_LENGTH ? value.substring(0, MAX_TEXT_LENGTH) : value;
            // never show a password in a message
            throw new InvalidValueException("ErrorValueNotValid", name, secret ? "********" : shown); // NOI18N
        }
    }

    private static void apply(ConnectionConfig config, @CheckForNull String userName, @CheckForNull String prefix,
            Map<String, String> values) throws InvalidValueException {
        PortAdapter adapter = config.getAdapter();
        SystemConnectionMemo memo = adapter.getSystemConnectionMemo();
        String oldPrefix = memo.getSystemPrefix();
        if (prefix != null && !memo.setSystemPrefix(prefix)) {
            throw new InvalidValueException("ErrorPrefixInUse", prefix);
        }
        if (userName != null && !memo.setUserName(userName)) {
            memo.setSystemPrefix(oldPrefix);
            throw new InvalidValueException("ErrorUserNameInUse", userName);
        }
        // the first parameter with a name wins, as in validate()
        List<String> fixed = parameters(config).stream()
                .filter(p -> !p.isOption()).map(Parameter::getName).collect(Collectors.toList());
        values.forEach((name, value) -> {
            if (!fixed.contains(name)) {
                adapter.setOptionState(name, value);
                return;
            }
            switch (name) {
                case SERIAL_PORT:
                    ((SerialPortAdapter) adapter).setPort(value);
                    break;
                case BAUD_RATE:
                    ((SerialPortAdapter) adapter).configureBaudRateFromNumber(value);
                    break;
                case HOST:
                    ((NetworkPortAdapter) adapter).setHostName(value);
                    break;
                case NETWORK_PORT:
                    ((NetworkPortAdapter) adapter).setPort(Integer.parseInt(value));
                    break;
                case USB_PORT:
                    ((UsbPortAdapter) adapter).setPort(value);
                    break;
                default:
                    break;
            }
        });
    }

    /**
     * Find a prefix that no other connection uses, starting with the default
     * prefix of the new port adapter. The memo of a new adapter only knows
     * the prefixes of running connections, not of connections that are
     * created but not yet running.
     */
    private String freePrefix(ConnectionConfig config) {
        String prefix = config.getAdapter().getSystemConnectionMemo().getSystemPrefix();
        String base = prefix.replaceAll("\\d+$", ""); // NOI18N
        int x = 2;
        while (!isPrefixFree(prefix, config)) {
            prefix = base + x++;
        }
        return prefix;
    }

    /**
     * Find a connection name that no other connection uses, starting with the
     * default name of the new port adapter.
     */
    private String freeUserName(ConnectionConfig config) {
        String base = config.getAdapter().getSystemConnectionMemo().getUserName();
        String userName = base;
        int x = 2;
        while (!isUserNameFree(userName, config)) {
            userName = base + x++;
        }
        return userName;
    }

    private static boolean isPrefixFree(String prefix, ConnectionConfig self) {
        return otherMemos(self).noneMatch(memo -> prefix.equals(memo.getSystemPrefix()));
    }

    private static boolean isUserNameFree(String userName, ConnectionConfig self) {
        return otherMemos(self).noneMatch(memo -> userName.equals(memo.getUserName()));
    }

    /**
     * Get the memos of the running connections and of the configured
     * connections, except the memo of self.
     */
    private static Stream<SystemConnectionMemo> otherMemos(ConnectionConfig self) {
        SystemConnectionMemo own = self.getAdapter().getSystemConnectionMemo();
        List<SystemConnectionMemo> memos = new ArrayList<>(InstanceManager.getList(SystemConnectionMemo.class));
        for (ConnectionConfig config : InstanceManager.getDefault(ConnectionConfigManager.class).getConnections()) {
            if (config.getAdapter() != null && config.getAdapter().getSystemConnectionMemo() != null) {
                memos.add(config.getAdapter().getSystemConnectionMemo());
            }
        }
        return memos.stream().filter(Objects::nonNull).filter(memo -> memo != own);
    }

    private interface GuiAction<T> {

        T run() throws InvalidValueException;
    }

    /**
     * Run an action on the GUI thread and give its exception to the caller.
     * {@link ThreadingUtil#runOnGUIwithReturn} only logs an exception, thus
     * the action catches it. This method throws an InvalidValueException
     * again, and a RuntimeException as the cause of an IllegalStateException.
     * If the action does not end for another reason, for example an Error,
     * this method throws an IllegalStateException.
     */
    private static <T> T onGui(GuiAction<T> action) throws InvalidValueException {
        AtomicReference<Exception> exception = new AtomicReference<>();
        AtomicBoolean done = new AtomicBoolean(false);
        T result = ThreadingUtil.runOnGUIwithReturn(() -> {
            try {
                T value = action.run();
                done.set(true);
                return value;
            } catch (InvalidValueException | RuntimeException ex) {
                exception.set(ex);
                return null;
            }
        });
        Exception ex = exception.get();
        if (ex instanceof InvalidValueException) {
            throw (InvalidValueException) ex;
        } else if (ex != null) {
            throw new IllegalStateException("Unable to configure the connection", ex); // NOI18N
        } else if (!done.get()) {
            // runOnGUIwithReturn logged an Error or an interruption
            throw new IllegalStateException("The configuration of the connection did not end"); // NOI18N
        }
        return result;
    }

    private static <T> T onGuiUnchecked(Supplier<T> action) {
        try {
            return onGui(action::get);
        } catch (InvalidValueException ex) {
            // an action of type Supplier cannot throw this exception
            throw new IllegalStateException(ex);
        }
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ConnectionConfigurator.class);
}
