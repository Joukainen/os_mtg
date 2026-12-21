CREATE TABLE IF NOT EXISTS account (
    name_key      VARCHAR(40)  PRIMARY KEY,
    name          VARCHAR(20)  NOT NULL,
    password_hash VARCHAR(200) NOT NULL,
    created_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL
);
