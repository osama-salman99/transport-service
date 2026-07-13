package work.osmosis.transport.model;

import java.util.List;

public record DeparturesResponse(Stop from, Stop to, List<Departure> departures) {}
