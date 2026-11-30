package apps;

import java.io.*;

import jmri.InstanceManager;
import jmri.PermissionManager;
import jmri.jmrit.permission.DefaultPermissionManager;

/**
 * Faceless configuration using terminal.
 *
 * @author Daniel Bergqvist (C) 2026
 */
class Config {

    private final BufferedReader input = new BufferedReader(new InputStreamReader(System.in));

    private final PermissionManager _pm = InstanceManager.getDefault(PermissionManager.class);
    private final PermissionManager _temporaryPM = ((DefaultPermissionManager)_pm).getTemporaryInstance();

    public void run() {
        try {
            while (true) {
                configurationMenu();
                String command = input.readLine();
                doCommand(command);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void configurationMenu() {
        System.out.println();
        System.out.println();
        System.out.println();
        System.out.println("Menu - enter the command and press <Enter>");
        System.out.println();
        System.out.format("Permission system is %s%n", _temporaryPM.isEnabled() ? "enabled" : "disabled");
        System.out.format("Current user is %s%n", _pm.getCurrentUserName());
        System.out.println();
        System.out.println("q  - quit the program");
        System.out.println();
        System.out.println("login - login");
        System.out.println("logout - logout");
        System.out.println();
        System.out.println("ep - enable permission system");
        System.out.println("dp - disable permission system");
        System.out.println("au - add user");
        System.out.println("ru - add user");
        System.out.println("cp - change password");
        System.out.println();
        System.out.println("Enter command: ");
        System.out.flush();
    }

    private void doCommand(String command) throws IOException {
        switch (command.toLowerCase()) {
            case "q":
                System.exit(0);
                break;

            case "login":
                System.out.println("Enter username:");
                String username = input.readLine();
                System.out.println("Enter password:");
                String password = input.readLine();
                System.out.flush();
                if (!_pm.login(username, password)) {
                    System.out.println("Bad username or password");
                    System.out.println("Press <Enter>");
                    System.out.flush();
                    input.readLine();
                }
                break;

            case "logout":
                _pm.logout();
                break;

            case "ep":
                _temporaryPM.setEnabled(true);
                _temporaryPM.storePermissionSettings();
                break;

            case "dp":
                _temporaryPM.setEnabled(false);
                _temporaryPM.storePermissionSettings();
                break;

            default:
                System.out.println("Unknown command: "+command);
        }
    }

}
