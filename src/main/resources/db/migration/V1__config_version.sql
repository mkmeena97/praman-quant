create table config_version (
    name          text        not null,
    version       integer     not null,
    sha256        char(64)    not null,
    first_seen_at timestamptz not null default now(),
    primary key (name, version)
);
