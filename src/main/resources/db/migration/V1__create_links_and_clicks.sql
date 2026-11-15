create sequence link_id_seq start with 1 increment by 1;

create table links (
    id            bigint       primary key,
    code          varchar(32)  not null unique,
    target_url    text         not null,
    custom_alias  boolean      not null default false,
    manage_token  char(64)     not null,
    created_at    timestamptz  not null default now(),
    expires_at    timestamptz
);

create index links_expires_at_idx on links (expires_at) where expires_at is not null;

create table clicks (
    id           bigint generated always as identity primary key,
    link_id      bigint       not null references links (id) on delete cascade,
    clicked_at   timestamptz  not null,
    referrer     varchar(255),
    browser      varchar(32)  not null,
    device       varchar(16)  not null,
    visitor_hash char(16)     not null
);

create index clicks_link_time_idx on clicks (link_id, clicked_at);
