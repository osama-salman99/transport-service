package work.osmosis.transport.model;

import java.util.List;

public record BoardResponse(List<Stop> stops, String direction, List<Departure> departures) {}
