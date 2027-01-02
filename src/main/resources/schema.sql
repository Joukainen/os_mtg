CREATE TABLE IF NOT EXISTS account (
    name_key      VARCHAR(40)  PRIMARY KEY,
    name          VARCHAR(20)  NOT NULL,
    password_hash VARCHAR(200) NOT NULL,
    created_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL
);

-- Games in progress, encrypted. They are deleted when they are finished.
CREATE TABLE IF NOT EXISTS saved_game (
    game_id  VARCHAR(36) PRIMARY KEY,
    data     BLOB        NOT NULL,
    saved_at TIMESTAMP   DEFAULT CURRENT_TIMESTAMP NOT NULL
);

-- Main deck and sideboard are JSON objects with the number of copies by card name.
CREATE TABLE IF NOT EXISTS deck (
    id        VARCHAR(36)  PRIMARY KEY,
    owner_key VARCHAR(40)  NOT NULL,
    name_key  VARCHAR(120) NOT NULL,
    name      VARCHAR(60)  NOT NULL,
    main      TEXT         NOT NULL,
    sideboard TEXT         NOT NULL,
    saved_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    UNIQUE (owner_key, name_key)
);

-- What a player changes between the games of a match, for each saved deck: a JSON list with a name, the cards that come in, and the cards that go out.
CREATE TABLE IF NOT EXISTS deck_plan (
    deck_id   VARCHAR(36) PRIMARY KEY,
    owner_key VARCHAR(40) NOT NULL,
    plans     TEXT        NOT NULL
);

-- Cubes that players have made. The cards are a JSON list of names, one of each.
CREATE TABLE IF NOT EXISTS cube (
    id        VARCHAR(36)  PRIMARY KEY,
    owner_key VARCHAR(40)  NOT NULL,
    name_key  VARCHAR(120) NOT NULL,
    name      VARCHAR(60)  NOT NULL,
    cards     TEXT         NOT NULL,
    saved_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    UNIQUE (owner_key, name_key)
);

-- What a player has chosen to show. A player who has never changed anything is missing.
CREATE TABLE IF NOT EXISTS profile (
    owner_key   VARCHAR(40) PRIMARY KEY,
    affiliation VARCHAR(16),
    hidden      BOOLEAN     NOT NULL
);

-- Codes for a new password, made by the owner of the server with deploy/osswe.sh. The time is in seconds since 1970.
CREATE TABLE IF NOT EXISTS password_reset (
    name_key    VARCHAR(40) PRIMARY KEY,
    code_hash   CHAR(64)    NOT NULL,
    valid_until BIGINT      NOT NULL
);

-- The picture a player has chosen. A table of its own, since the profile table was there first.
CREATE TABLE IF NOT EXISTS avatar (
    owner_key VARCHAR(40) PRIMARY KEY,
    avatar    VARCHAR(20) NOT NULL
);

-- The back a player has chosen for their cards.
CREATE TABLE IF NOT EXISTS sleeve (
    owner_key VARCHAR(40) PRIMARY KEY,
    sleeve    VARCHAR(20) NOT NULL
);

-- The sleeves that belong to one player, who has written the code for them.
CREATE TABLE IF NOT EXISTS unlocked_sleeve (
    sleeve    VARCHAR(20) PRIMARY KEY,
    owner_key VARCHAR(40) NOT NULL
);

-- How well a player does, by kind: CASUAL or RANKED. A player without matches is missing.
CREATE TABLE IF NOT EXISTS rating (
    owner_key VARCHAR(40) NOT NULL,
    kind      VARCHAR(10) NOT NULL,
    rating    INTEGER     NOT NULL,
    wins      INTEGER     NOT NULL,
    losses    INTEGER     NOT NULL,
    draws     INTEGER     NOT NULL,
    PRIMARY KEY (owner_key, kind)
);

-- How much the server is used, for its owner. Only numbers, and never who played. usage_now has one row, and its time is in seconds since 1970.
CREATE TABLE IF NOT EXISTS usage_now (
    id         INTEGER PRIMARY KEY,
    counted_at BIGINT  NOT NULL,
    online     INTEGER NOT NULL,
    games      INTEGER NOT NULL,
    drafts     INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS usage_day (
    day         CHAR(10) PRIMARY KEY,
    players     INTEGER  NOT NULL,
    most_online INTEGER  NOT NULL,
    games       INTEGER  NOT NULL
);

-- The email address an account was made with, as a keyed hash. The address itself is not stored. An account from before addresses were needed is missing.
CREATE TABLE IF NOT EXISTS account_email (
    name_key   VARCHAR(40) PRIMARY KEY,
    email_hash CHAR(64)    NOT NULL UNIQUE
);

-- Accounts that wait for the code that was sent. The time is in seconds since 1970.
CREATE TABLE IF NOT EXISTS signup (
    code_hash     CHAR(64)     PRIMARY KEY,
    name_key      VARCHAR(40)  NOT NULL,
    name          VARCHAR(20)  NOT NULL,
    password_hash VARCHAR(200) NOT NULL,
    email_hash    CHAR(64)     NOT NULL,
    valid_until   BIGINT       NOT NULL
);

-- Decks from drafts. The sideboard is what was drafted and not played, so both together are the whole draft.
CREATE TABLE IF NOT EXISTS limited_deck (
    id        VARCHAR(36)  PRIMARY KEY,
    owner_key VARCHAR(40)  NOT NULL,
    name      VARCHAR(60)  NOT NULL,
    main      TEXT         NOT NULL,
    sideboard TEXT         NOT NULL,
    saved_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL
);

-- The drafts of open cards that a player has won against a robot. The time is in seconds since 1970.
CREATE TABLE IF NOT EXISTS grid_win (
    owner_key VARCHAR(40) NOT NULL,
    draft_id  VARCHAR(36) NOT NULL,
    won_at    BIGINT      NOT NULL,
    PRIMARY KEY (owner_key, draft_id)
);

-- The ranked matches of each season. winner is 1 or 2, and 0 for a draw. The time is in seconds since 1970, also below.
CREATE TABLE IF NOT EXISTS season_match (
    id        VARCHAR(36) PRIMARY KEY,
    season    INTEGER     NOT NULL,
    one_key   VARCHAR(40) NOT NULL,
    two_key   VARCHAR(40) NOT NULL,
    winner    INTEGER     NOT NULL,
    played_at BIGINT      NOT NULL
);

-- The seasons that are over, and the best players in each.
CREATE TABLE IF NOT EXISTS season_end (
    season   INTEGER PRIMARY KEY,
    ended_at BIGINT  NOT NULL
);
CREATE TABLE IF NOT EXISTS season_place (
    season    INTEGER     NOT NULL,
    place     INTEGER     NOT NULL,
    owner_key VARCHAR(40) NOT NULL,
    PRIMARY KEY (season, place)
);

-- Decks that a player has sent to another, until the other keeps it or throws it away. The time is in seconds since 1970.
CREATE TABLE IF NOT EXISTS sent_deck (
    id        VARCHAR(36)  PRIMARY KEY,
    owner_key VARCHAR(40)  NOT NULL,
    from_key  VARCHAR(40)  NOT NULL,
    name      VARCHAR(60)  NOT NULL,
    main      TEXT         NOT NULL,
    sideboard TEXT         NOT NULL,
    text      VARCHAR(200) NOT NULL,
    sent_at   BIGINT       NOT NULL
);

-- Players that the owner of the row does not want anything from.
CREATE TABLE IF NOT EXISTS blocked_player (
    owner_key   VARCHAR(40) NOT NULL,
    blocked_key VARCHAR(40) NOT NULL,
    PRIMARY KEY (owner_key, blocked_key)
);

-- Who plays in the league of each month, like 2027-02, or has signed up for it. group_number is missing until the league begins. The note is for the others in the group.
CREATE TABLE IF NOT EXISTS league_player (
    league       CHAR(7)      NOT NULL,
    owner_key    VARCHAR(40)  NOT NULL,
    group_number INTEGER,
    signed_at    BIGINT       NOT NULL,
    note         VARCHAR(120) NOT NULL,
    PRIMARY KEY (league, owner_key)
);

-- The deck that a player has signed up with: the number of copies by card name, as JSON. It can only be changed before the league begins.
CREATE TABLE IF NOT EXISTS league_deck (
    league    CHAR(7)     NOT NULL,
    owner_key VARCHAR(40) NOT NULL,
    name      VARCHAR(60) NOT NULL,
    main      TEXT        NOT NULL,
    sideboard TEXT        NOT NULL,
    PRIMARY KEY (league, owner_key)
);

-- round is 0 in the groups, and number is then that of the group. winner is 1 or 2, 0 for a draw and -1 until there is one.
-- suggested_time is when they want to play, and suggested_by is 1 or 2. one_answered is when the first player first suggested a time or said yes to one.
CREATE TABLE IF NOT EXISTS league_match (
    league      CHAR(7)     NOT NULL,
    round       INTEGER     NOT NULL,
    number      INTEGER     NOT NULL,
    one_key     VARCHAR(40) NOT NULL,
    two_key     VARCHAR(40) NOT NULL,
    seed_one    INTEGER     NOT NULL,
    seed_two    INTEGER     NOT NULL,
    playing     INTEGER     DEFAULT 0  NOT NULL,
    winner      INTEGER     DEFAULT -1 NOT NULL,
    games_one   INTEGER     DEFAULT 0  NOT NULL,
    games_two   INTEGER     DEFAULT 0  NOT NULL,
    games_drawn INTEGER     DEFAULT 0  NOT NULL,
    ended_at    BIGINT,
    unplayed       INTEGER DEFAULT 0 NOT NULL,
    suggested_by   INTEGER DEFAULT 0 NOT NULL,
    suggested_time BIGINT,
    agreed         INTEGER DEFAULT 0 NOT NULL,
    one_answered   BIGINT,
    two_answered   BIGINT,
    PRIMARY KEY (league, round, one_key, two_key)
);

-- stage is GROUPS, CUP or OVER.
CREATE TABLE IF NOT EXISTS league_state (
    league     CHAR(7)     PRIMARY KEY,
    stage      VARCHAR(10) NOT NULL,
    winner_key VARCHAR(40)
);

-- What the owner of the server has turned on (1) or off (0) for everybody.
CREATE TABLE IF NOT EXISTS owner_choice (
    name   VARCHAR(40) PRIMARY KEY,
    chosen INTEGER     NOT NULL
);
