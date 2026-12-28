package jmri.jmrit.operations.trains.trainbuilder;

import java.awt.Color;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import jmri.InstanceManager;
import jmri.jmrit.operations.OperationsTestCase;
import jmri.jmrit.operations.locations.*;
import jmri.jmrit.operations.rollingstock.cars.Car;
import jmri.jmrit.operations.rollingstock.cars.CarManager;
import jmri.jmrit.operations.routes.*;
import jmri.jmrit.operations.setup.Setup;
import jmri.jmrit.operations.trains.Train;
import jmri.jmrit.operations.trains.TrainManager;
import jmri.util.JUnitOperationsUtil;

import org.junit.Assert;
import org.junit.jupiter.api.Test;

/**
 * Tests for the TrainCommon class
 *
 * @author Paul Bender Copyright (C) 2015
 */
public class TrainCommonTest extends OperationsTestCase {

    @Test
    public void testGetDate_DateArgument() {        
        String date = TrainCommon.getDate(LocalDateTime.now());
        Assert.assertNotNull("Date String", date);
    }

    @Test
    public void testGetDate_BooleanArgument() {
        String date = TrainCommon.getDate(false);
        Assert.assertNotNull("Date String", date);
    }

    @Test
    public void testGetTextColorString() {
        String testString = TrainCommon.formatColorString("Test Color Text", Color.YELLOW);
        Assert.assertEquals("text", "Test Color Text", TrainCommon.getOnlyText(testString));
        Assert.assertEquals("text is not bold", false, TrainCommon.isTextBold(testString));
    }

    @Test
    public void testGetTextColor() {
        String testString = TrainCommon.formatColorString("Test Color Text", Color.YELLOW);
        Assert.assertEquals("text", Color.YELLOW, TrainCommon.getTextColor(testString));
    }
    
    @Test
    public void testGetTextBoldString() {
        String testString = TrainCommon.formatColorString("Test Color Text", Color.YELLOW, true);
        Assert.assertEquals("text is bold", true, TrainCommon.isTextBold(testString));
    }
    
    
    @Test
    public void testGetTextNotBoldString() {
        String testString = TrainCommon.formatColorString("Test Color Text", Color.YELLOW, false);
        Assert.assertEquals("text is not bold", false, TrainCommon.isTextBold(testString));
    }
    
    @Test
    public void testSetoutUtilityCarsLocal() {
        JUnitOperationsUtil.initOperationsData();
        CarManager cmanager = InstanceManager.getDefault(CarManager.class);
        
        List<Car> cars = cmanager.getList();
        Assert.assertEquals("Confirm list size", 9, cars.size());
        
        for (Car car : cars) {
            car.setUtility(true);
        }
        
        String[] format = Setup.getLocalSwitchListMessageFormat();
        format[3] = " "; //remove length argument from format
        Setup.setLocalSwitchListMessageFormat(format);
        Setup.setSwitchListFormatSameAsManifest(false);
        
        TrainCommon tc = new TrainCommon();
        // select car type "Boxcar"
        String s = tc.setoutUtilityCars(cars, cars.get(0), TrainCommon.LOCAL, TrainCommon.IS_MANIFEST);
        Assert.assertEquals("Confirm text", " 4   Boxcar 40' E from North End 2 to ", s);
        
        s = tc.setoutUtilityCars(cars, cars.get(0), TrainCommon.LOCAL, TrainCommon.IS_MANIFEST);
        Assert.assertNull("should be null", s);
        
        // select car type "Caboose"
        s = tc.setoutUtilityCars(cars, cars.get(4), TrainCommon.LOCAL, !TrainCommon.IS_MANIFEST);
        Assert.assertEquals("Confirm text", " 2   Caboose from North End 1 to  Test Car CP C10099 Comment", s);
        
        s = tc.setoutUtilityCars(cars, cars.get(4), TrainCommon.LOCAL, !TrainCommon.IS_MANIFEST);
        Assert.assertNull("should be null", s);
    }
    
    @Test
    public void testSetoutUtilityCars() {
        JUnitOperationsUtil.initOperationsData();
        CarManager cmanager = InstanceManager.getDefault(CarManager.class);
        
        List<Car> cars = cmanager.getList();
        Assert.assertEquals("Confirm list size", 9, cars.size());
        
        for (Car car : cars) {
            car.setUtility(true);
        }
        
        String[] format = Setup.getDropSwitchListMessageFormat();
        format[3] = " "; //remove length argument from format
        Setup.setDropSwitchListMessageFormat(format);
        Setup.setSwitchListFormatSameAsManifest(false);
        
        TrainCommon tc = new TrainCommon();
        // select car type "Boxcar"
        String s = tc.setoutUtilityCars(cars, cars.get(0), !TrainCommon.LOCAL, TrainCommon.IS_MANIFEST);
        Assert.assertEquals("Confirm text", " 4   Boxcar 40' E to ", s);
        
        s = tc.setoutUtilityCars(cars, cars.get(0), !TrainCommon.LOCAL, TrainCommon.IS_MANIFEST);
        Assert.assertNull("should be null", s);
        
        // select car type "Caboose"
        s = tc.setoutUtilityCars(cars, cars.get(4), !TrainCommon.LOCAL, !TrainCommon.IS_MANIFEST);
        Assert.assertEquals("Confirm text", " 2   Caboose to  Test Car CP C10099 Comment", s);
        
        s = tc.setoutUtilityCars(cars, cars.get(4), !TrainCommon.LOCAL, !TrainCommon.IS_MANIFEST);
        Assert.assertNull("should be null", s);
    }
    
    @Test
    public void testBlockCarsByTrackSortByTrack() {
        LocationManager lmanager = InstanceManager.getDefault(LocationManager.class);
        Location west = lmanager.newLocation("West");
        Location middle = lmanager.newLocation("Middle");
        Location east = lmanager.newLocation("East");
        Track westTrack = addSpur(west, "West Spur");
        Track alpha = addSpur(middle, "Alpha");
        Track bravo = addSpur(middle, "Bravo");
        Track eastTrack = addSpur(east, "East Spur");

        Route route = InstanceManager.getDefault(RouteManager.class).newRoute("Route");
        RouteLocation rlWest = route.addLocation(west);
        RouteLocation rlMiddle = route.addLocation(middle);
        RouteLocation rlEast = route.addLocation(east);
        Train train = InstanceManager.getDefault(TrainManager.class).newTrain("Train");
        train.setRoute(route);

        List<Car> cars = new ArrayList<>();
        cars.add(addCar("1", train, bravo, rlMiddle, eastTrack, rlEast)); // pick up
        cars.add(addCar("2", train, alpha, rlMiddle, eastTrack, rlEast)); // pick up
        cars.add(addCar("3", train, westTrack, rlWest, bravo, rlMiddle)); // set out
        cars.add(addCar("4", train, westTrack, rlWest, alpha, rlMiddle)); // set out
        cars.add(addCar("5", train, alpha, rlMiddle, bravo, rlMiddle)); // local move
        cars.add(addCar("6", train, bravo, rlMiddle, alpha, rlMiddle)); // local move

        Setup.setPickupManifestMessageFormat(new String[]{Setup.NUMBER});
        Setup.setDropManifestMessageFormat(new String[]{Setup.NUMBER});
        Setup.setLocalManifestMessageFormat(new String[]{Setup.NUMBER});
        Setup.setPickupCarPrefix("Pickup");
        Setup.setDropCarPrefix("Setout");
        Setup.setLocalPrefix("Move");
        Setup.setGroupCarMoves(true);
        Setup.setSortByTrackNameEnabled(true);

        // with headers, each type of work is sorted by track within its block
        Setup.setPrintHeadersEnabled(true);
        Assert.assertEquals("headers",
                Arrays.asList("Pickup 2", "Pickup 1", "Move 6", "Move 5", "Setout 4", "Setout 3"),
                getCarLines(train, cars, rlMiddle));

        // without grouped moves, pick ups are still first
        Setup.setGroupCarMoves(false);
        Assert.assertEquals("moves not grouped",
                Arrays.asList("Pickup 2", "Pickup 1", "Setout 4", "Move 6", "Setout 3", "Move 5"),
                getCarLines(train, cars, rlMiddle));
        Setup.setGroupCarMoves(true);

        // without headers, all of the work for a track is together
        Setup.setPrintHeadersEnabled(false);
        Assert.assertEquals("no headers",
                Arrays.asList("Pickup 2", "Move 6", "Setout 4", "Pickup 1", "Move 5", "Setout 3"),
                getCarLines(train, cars, rlMiddle));
    }

    /**
     * The 2nd of two locations with the same name needs its own headers, since
     * its pick ups follow the set outs from the 1st location.
     */
    @Test
    public void testBlockCarsByTrackSortByTrackSameName() {
        LocationManager lmanager = InstanceManager.getDefault(LocationManager.class);
        Location west = lmanager.newLocation("West");
        Location middle = lmanager.newLocation("Middle");
        Location east = lmanager.newLocation("East");
        Track westTrack = addSpur(west, "West Spur");
        Track alpha = addSpur(middle, "Alpha");
        Track eastTrack = addSpur(east, "East Spur");

        Route route = InstanceManager.getDefault(RouteManager.class).newRoute("Route");
        RouteLocation rlWest = route.addLocation(west);
        RouteLocation rlMiddle = route.addLocation(middle);
        RouteLocation rlMiddle2 = route.addLocation(middle);
        RouteLocation rlEast = route.addLocation(east);
        Train train = InstanceManager.getDefault(TrainManager.class).newTrain("Train");
        train.setRoute(route);

        List<Car> cars = new ArrayList<>();
        cars.add(addCar("1", train, westTrack, rlWest, alpha, rlMiddle)); // set out
        cars.add(addCar("2", train, alpha, rlMiddle2, eastTrack, rlEast)); // pick up

        Setup.setPickupManifestMessageFormat(new String[]{Setup.NUMBER});
        Setup.setDropManifestMessageFormat(new String[]{Setup.NUMBER});
        Setup.setPickupCarPrefix("Pickup");
        Setup.setDropCarPrefix("Setout");
        Setup.setSortByTrackNameEnabled(true);
        Setup.setPrintHeadersEnabled(true);

        StringWriter out = new StringWriter();
        TrainCommon common = new TrainCommon();
        try (PrintWriter file = new PrintWriter(out)) {
            common.blockCarsByTrack(file, train, cars, rlMiddle, true, TrainCommon.IS_MANIFEST);
        }
        StringWriter out2 = new StringWriter();
        try (PrintWriter file = new PrintWriter(out2)) {
            common.blockCarsByTrack(file, train, cars, rlMiddle2, false, TrainCommon.IS_MANIFEST);
        }
        String header = common.getPickupCarHeader(TrainCommon.IS_MANIFEST, !TrainCommon.IS_TWO_COLUMN_TRACK);
        Assert.assertTrue("pick up header", out2.toString().contains(header.trim()));
    }

    private static Track addSpur(Location location, String name) {
        Track track = location.addTrack(name, Track.SPUR);
        track.setLength(1000);
        return track;
    }

    private static Car addCar(String number, Train train, Track from, RouteLocation rl, Track to,
            RouteLocation rld) {
        Car car = JUnitOperationsUtil.createAndPlaceCar("AA", number, "Boxcar", "40", from, 0);
        car.setTrain(train);
        car.setRouteLocation(rl);
        car.setRouteDestination(rld);
        car.setDestination(to.getLocation(), to);
        return car;
    }

    // returns the car lines, without headers or separators
    private static List<String> getCarLines(Train train, List<Car> cars, RouteLocation rl) {
        StringWriter out = new StringWriter();
        try (PrintWriter file = new PrintWriter(out)) {
            new TrainCommon().blockCarsByTrack(file, train, cars, rl, true, TrainCommon.IS_MANIFEST);
        }
        return out.toString().lines().map(line -> line.trim().replaceAll(" +", " "))
                .filter(line -> line.matches("(Pickup|Setout|Move) \\d")).collect(Collectors.toList());
    }

    @Test
    public void testConvertStringTime() {
        Assert.assertEquals("blank time", 0, TrainCommon.convertStringTime(""));
        // 21 x 60 + 45
        Assert.assertEquals("time", 1305, TrainCommon.convertStringTime("21:45"));
        // 10 x 60 + 5
        Assert.assertEquals("am time", 605, TrainCommon.convertStringTime("10:05 AM"));
        // 9 x 60 + 12 x 60 + 3
        Assert.assertEquals("pm time", 1263, TrainCommon.convertStringTime("9:03 PM"));
        // 3 x 24 x 60 + 3 x 60 + 17
        Assert.assertEquals("time with days", 4,517, TrainCommon.convertStringTime("3:03:17"));
        // 20 x 24 x 60 + 6 x 60 + 12 x 60 + 1
        Assert.assertEquals("pm time with days", 29881, TrainCommon.convertStringTime("20:06:01 PM"));
        // test 12 in the morning
        Assert.assertEquals("am time", 5, TrainCommon.convertStringTime("12:05 AM"));
        // test 12 afternoon 12 x 60 + 4
        Assert.assertEquals("pm time", 724, TrainCommon.convertStringTime("12:04 PM"));
        // 30 x 24 x 60 + 12 x 60 + 59
        Assert.assertEquals("pm time with days", 43979, TrainCommon.convertStringTime("30:12:59 PM"));
    }
    
    @Test
    public void testConvertStringToLocalDateTime() {
        Assert.assertEquals("blank time", null, TrainCommon.convertStringToLocalDateTime(""));

        LocalDateTime dateTime = LocalDateTime.of(1956, 12, 1, 21, 45, 01);
        Assert.assertEquals("MM/dd/yyyy HH:mm:ss", dateTime, TrainCommon.convertStringToLocalDateTime("12/01/1956 21:45:01"));
 
        dateTime = LocalDateTime.of(1956, 12, 1, 10, 5);
        Assert.assertEquals("MM/dd/yyyy hh:mm a", dateTime, TrainCommon.convertStringToLocalDateTime("12/01/1956 10:05 AM"));

        dateTime = LocalDateTime.of(1956, 12, 1, 21, 3);
        Assert.assertEquals("MM/dd/yyyy hh:mm a", dateTime, TrainCommon.convertStringToLocalDateTime("12/01/1956 09:03 PM"));
        
        dateTime = LocalDateTime.of(1956, 12, 1, 3, 3);
        Assert.assertEquals("MM/dd/yyyy HH:mm", dateTime, TrainCommon.convertStringToLocalDateTime("12/01/1956 03:03"));
    }
    
    
    
}
