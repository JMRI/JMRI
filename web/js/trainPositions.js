/*
 * The Train Positions page: where train tracking has each train, from the JSON
 * server's train records. JMRI sends a record when it changes, and the list
 * when a train is added or removed.
 */
$(document).ready(function () {

    var trains = {}; // each train's data, by its name

    // how a train's state is coloured: a train to look for in red, one not seen for certain in yellow
    var colours = { STALLED: "danger", LOST: "danger", AMBIGUOUS: "warning", ESTIMATED: "warning" };

    // Text from JMRI is put in as text, never as HTML: a train or Block can have any name
    function row(train) {
        var state = train.placed ? train.state : $("#trains").data("not-on-layout");
        return $("<tr>").addClass(train.placed ? colours[train.confidence] : "text-muted").append(
            $("<td>").text(train.name),
            $("<td>").text(train.blockNames.join(", ")),
            $("<td>").text(state),
            $("<td>").append($("<small>").text(train.why)));
    }

    // trains on the layout first, then by name
    function show() {
        var list = Object.keys(trains).map(function (name) {
            return trains[name];
        }).sort(function (a, b) {
            return (b.placed - a.placed) || a.name.localeCompare(b.name, undefined, { numeric: true });
        });
        $("#trains tbody").empty().append(list.map(row));
        $("#trains").toggleClass("hidden", list.length === 0);
        $("#no-trains").toggleClass("hidden", list.length !== 0);
        $("#getting-trains, #connection-lost").addClass("hidden");
    }

    var jmri = $.JMRI({
        hello: function () {
            jmri.getList("trainRecords"); // and each change from then on
        },
        close: function () {
            $("#connection-lost").removeClass("hidden");
        },
        console: function (message) {
            var data = JSON.parse(message);
            if ($.isArray(data)) {
                if (data.length && data[0].type !== "trainRecord") {
                    return; // for another part of the page
                }
                trains = {};
                data.forEach(function (item) {
                    trains[item.data.name] = item.data;
                });
                show();
            } else if (data.type === "trainRecord") {
                trains[data.data.name] = data.data;
                show();
            }
        }
    });
});
