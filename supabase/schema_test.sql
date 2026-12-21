create schema if not exists rendershift_test;

do $$
begin
  if to_regclass('public.rendershift_cloud_data_test') is not null
     and to_regclass('rendershift_test.rendershift_cloud_data_test') is null then
    alter table public.rendershift_cloud_data_test set schema rendershift_test;
  end if;
end
$$;

create table if not exists rendershift_test.rendershift_cloud_data_test (
  user_id uuid primary key references auth.users (id) on delete cascade,
  payload jsonb not null check (jsonb_typeof(payload) = 'object'),
  updated_at timestamptz not null default now()
);

alter table rendershift_test.rendershift_cloud_data_test enable row level security;

revoke all on schema rendershift_test from public, anon;
grant usage on schema rendershift_test to authenticated;

revoke all on rendershift_test.rendershift_cloud_data_test from public, anon;
grant select, insert, update, delete on rendershift_test.rendershift_cloud_data_test to authenticated;

drop policy if exists "Users can access their own RenderShift test data"
  on rendershift_test.rendershift_cloud_data_test;

create policy "Users can access their own RenderShift test data"
  on rendershift_test.rendershift_cloud_data_test
  for all
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

create table if not exists rendershift_test.rendershift_device_activation_test (
  device_id text primary key,
  activation_password text not null,
  activated_at timestamptz,
  updated_at timestamptz not null default now()
);

alter table rendershift_test.rendershift_device_activation_test enable row level security;

revoke all on rendershift_test.rendershift_device_activation_test from public, anon;
grant select, insert, update on rendershift_test.rendershift_device_activation_test to anon;

drop policy if exists "RenderShift test activation records"
  on rendershift_test.rendershift_device_activation_test;

create policy "RenderShift test activation records"
  on rendershift_test.rendershift_device_activation_test
  for all
  to anon
  using (true)
  with check (true);
