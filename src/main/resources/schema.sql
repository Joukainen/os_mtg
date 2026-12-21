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

-- What a player has chosen to show. A player who has never changed anything is missing.
CREATE TABLE IF NOT EXISTS profile (
    owner_key   VARCHAR(40) PRIMARY KEY,
    affiliation VARCHAR(16),
    hidden      BOOLEAN     NOT NULL
);
