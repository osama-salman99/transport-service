-- Run at every start; each table is made only when it is missing.

-- The stops the trips use: a drgl stop code, a name, and where it is.
CREATE TABLE IF NOT EXISTS stop (
    code       VARCHAR(40)      PRIMARY KEY,
    name       VARCHAR(80)      NOT NULL,
    lat        DOUBLE PRECISION NOT NULL,
    lon        DOUBLE PRECISION NOT NULL,
    sort_order INTEGER          NOT NULL DEFAULT 0
);

-- The trips the board offers. from_stops and to_stops are stop codes separated by commas, most
-- preferred first; pair_id is the same trip the other way.
CREATE TABLE IF NOT EXISTS trip (
    id          VARCHAR(40)   PRIMARY KEY,
    name        VARCHAR(60)   NOT NULL,
    pair_id     VARCHAR(40),
    show_alight BOOLEAN       NOT NULL DEFAULT FALSE,
    from_stops  VARCHAR(1000) NOT NULL,
    to_stops    VARCHAR(1000) NOT NULL,
    sort_order  INTEGER       NOT NULL DEFAULT 0
);

-- The lines seen serving the trips, worked out by the app itself (LineService).
CREATE TABLE IF NOT EXISTS seen_line (
    line_key  VARCHAR(40)   PRIMARY KEY,
    line      VARCHAR(20)   NOT NULL,
    mode      VARCHAR(10)   NOT NULL,
    trip_id   VARCHAR(40)   NOT NULL,
    stops     VARCHAR(1000) NOT NULL,
    head_lat  DOUBLE PRECISION,
    head_lon  DOUBLE PRECISION,
    tail_lat  DOUBLE PRECISION,
    tail_lon  DOUBLE PRECISION,
    last_seen BIGINT        NOT NULL
);

-- An optional hand-drawn map for the home screen (MapDrawingStore): one row, id 1, holding JSON.
CREATE TABLE IF NOT EXISTS map_drawing (
    id   INTEGER        PRIMARY KEY,
    body VARCHAR(70000) NOT NULL
);
