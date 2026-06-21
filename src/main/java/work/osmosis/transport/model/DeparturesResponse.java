package work.osmosis.transport.model;

import java.util.List;

public record DeparturesResponse(
        List<Departure> fromLangeGracht,
        List<Departure> fromHofVanHeuvel
) {}
