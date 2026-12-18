create table if not exists public.rendershift_cloud_data (
  user_id uuid primary key references auth.users (id) on delete cascade,
  payload jsonb not null check (jsonb_typeof(payload) = 'object'),
  updated_at timestamptz not null default now()
);

alter table public.rendershift_cloud_data enable row level security;

revoke all on public.rendershift_cloud_data from anon;
grant select, insert, update, delete on public.rendershift_cloud_data to authenticated;

drop policy if exists "Users can access their own RenderShift data"
  on public.rendershift_cloud_data;

create policy "Users can access their own RenderShift data"
  on public.rendershift_cloud_data
  for all
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);
