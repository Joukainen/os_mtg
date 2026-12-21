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
