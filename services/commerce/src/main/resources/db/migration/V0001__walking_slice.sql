create table service_notice (
  id uuid primary key,
  body varchar(280) not null,
  created_at timestamptz not null
);

create table notice_delivery (
  notice_id uuid primary key references service_notice,
  delivered_at timestamptz not null
);

grant select, insert on service_notice, notice_delivery to commerce_app;
