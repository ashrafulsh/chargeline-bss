alter table tenant
  add column number_prefix varchar(4) check (number_prefix ~ '^[A-Z][A-Z0-9]{1,3}$');

update tenant
   set number_prefix = upper(left(rpad(replace(slug, '-', ''), 2, 'x'), 2));

alter table tenant alter column number_prefix set not null;
