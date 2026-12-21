-- Secure, one-time RenderShift device activation (test environment).
-- Exposes only RPC functions through the rendershift_test Data API schema.

create schema if not exists rendershift_test;

-- Retire the previous insecure public activation endpoint.
do $
begin
  if to_regclass('rendershift_test.rendershift_device_activation_test') is not null then
    execute 'drop policy if exists "RenderShift test activation records" on rendershift_test.rendershift_device_activation_test';
    execute 'revoke all on table rendershift_test.rendershift_device_activation_test from public, anon, authenticated';
  end if;
end
$;

-- Only hashes are stored. Plain-text activation codes are shown once in the owner UI.
create table if not exists rendershift_test.rendershift_device_activations (
  device_id text primary key,
  password_hash text,
  code_expires_at timestamptz,
  activated_at timestamptz,
  revoked_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint rendershift_device_activations_device_id_length
    check (char_length(device_id) between 8 and 160),
  constraint rendershift_device_activations_hash_format
    check (password_hash is null or password_hash ~ '^[0-9a-f]{64}$')
);

alter table rendershift_test.rendershift_device_activations enable row level security;
revoke all on table rendershift_test.rendershift_device_activations
  from public, anon, authenticated;

-- Owner accounts are created in Supabase Auth, then explicitly allow-listed here.
create table if not exists rendershift_test.rendershift_activation_owners (
  user_id uuid primary key references auth.users(id) on delete cascade,
  created_at timestamptz not null default now()
);

alter table rendershift_test.rendershift_activation_owners enable row level security;
revoke all on table rendershift_test.rendershift_activation_owners
  from public, anon, authenticated;

-- A new code replaces any pending code for the same device.
-- Only allow-listed, signed-in owners can issue a code.
create or replace function rendershift_test.issue_render_shift_activation(
  p_device_id text,
  p_password_hash text,
  p_ttl_minutes integer default 1440
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, rendershift_test
as $$
declare
  v_device_id text := btrim(p_device_id);
  v_expiry timestamptz;
begin
  if auth.uid() is null or not exists (
    select 1
    from rendershift_test.rendershift_activation_owners o
    where o.user_id = auth.uid()
  ) then
    raise exception 'Owner access required' using errcode = '42501';
  end if;

  if v_device_id is null or char_length(v_device_id) < 8
     or char_length(v_device_id) > 160 then
    raise exception 'Invalid device ID' using errcode = '22023';
  end if;

  if p_password_hash is null or p_password_hash !~ '^[0-9a-f]{64}$' then
    raise exception 'Invalid password hash' using errcode = '22023';
  end if;

  if p_ttl_minutes is null or p_ttl_minutes < 5 or p_ttl_minutes > 1440 then
    raise exception 'Code lifetime must be between 5 and 1440 minutes'
      using errcode = '22023';
  end if;

  v_expiry := now() + make_interval(mins => p_ttl_minutes);

  insert into rendershift_test.rendershift_device_activations
    (device_id, password_hash, code_expires_at, activated_at, revoked_at, updated_at)
  values
    (v_device_id, lower(p_password_hash), v_expiry, null, null, now())
  on conflict (device_id) do update
    set password_hash = excluded.password_hash,
        code_expires_at = excluded.code_expires_at,
        activated_at = null,
        revoked_at = null,
        updated_at = now();

  return jsonb_build_object(
    'device_id', v_device_id,
    'expires_at', v_expiry,
    'status', 'pending'
  );
end;
$$;

-- Atomic one-time redemption. The code is erased as part of the same update.
create or replace function rendershift_test.redeem_render_shift_activation(
  p_device_id text,
  p_password_hash text
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, rendershift_test
as $$
declare
  v_rows integer;
begin
  if p_device_id is null or p_password_hash is null
     or p_password_hash !~ '^[0-9a-f]{64}$' then
    return false;
  end if;

  update rendershift_test.rendershift_device_activations
     set activated_at = now(),
         password_hash = null,
         code_expires_at = null,
         updated_at = now()
   where device_id = btrim(p_device_id)
     and password_hash = lower(p_password_hash)
     and code_expires_at > now()
     and activated_at is null
     and revoked_at is null;

  get diagnostics v_rows = row_count;
  return v_rows = 1;
end;
$$;

-- Owner-only device list. No plain-text passwords are returned.
create or replace function rendershift_test.list_render_shift_devices()
returns table (
  device_id text,
  activated_at timestamptz,
  code_expires_at timestamptz,
  revoked_at timestamptz,
  created_at timestamptz,
  updated_at timestamptz
)
language plpgsql
security definer
set search_path = pg_catalog, rendershift_test
as $$
begin
  if auth.uid() is null or not exists (
    select 1
    from rendershift_test.rendershift_activation_owners o
    where o.user_id = auth.uid()
  ) then
    raise exception 'Owner access required' using errcode = '42501';
  end if;

  return query
    select a.device_id, a.activated_at, a.code_expires_at,
           a.revoked_at, a.created_at, a.updated_at
      from rendershift_test.rendershift_device_activations a
     order by a.updated_at desc;
end;
$$;

-- Owner-only revocation. A revoked device must receive a newly issued code.
create or replace function rendershift_test.revoke_render_shift_device(
  p_device_id text
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, rendershift_test
as $$
declare
  v_rows integer;
begin
  if auth.uid() is null or not exists (
    select 1
    from rendershift_test.rendershift_activation_owners o
    where o.user_id = auth.uid()
  ) then
    raise exception 'Owner access required' using errcode = '42501';
  end if;

  update rendershift_test.rendershift_device_activations
     set revoked_at = now(),
         password_hash = null,
         code_expires_at = null,
         updated_at = now()
   where device_id = btrim(p_device_id);

  get diagnostics v_rows = row_count;
  return v_rows = 1;
end;
$$;

-- PostgreSQL grants EXECUTE to PUBLIC by default; explicitly close that path.
revoke all on function rendershift_test.issue_render_shift_activation(text, text, integer)
  from public, anon, authenticated;
revoke all on function rendershift_test.redeem_render_shift_activation(text, text)
  from public, anon, authenticated;
revoke all on function rendershift_test.list_render_shift_devices()
  from public, anon, authenticated;
revoke all on function rendershift_test.revoke_render_shift_device(text)
  from public, anon, authenticated;

grant usage on schema rendershift_test to anon, authenticated;
grant execute on function rendershift_test.redeem_render_shift_activation(text, text)
  to anon, authenticated;
grant execute on function rendershift_test.issue_render_shift_activation(text, text, integer)
  to authenticated;
grant execute on function rendershift_test.list_render_shift_devices()
  to authenticated;
grant execute on function rendershift_test.revoke_render_shift_device(text)
  to authenticated;
