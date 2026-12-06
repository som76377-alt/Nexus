-- Lightweight room chat typing state and per-member read cursors.
-- The client may read room-scoped state but can only mutate it through these
-- membership-checked SECURITY DEFINER RPCs.
create table if not exists public.room_typing (
  room_id uuid not null references public.rooms(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  last_typing_at timestamptz not null default now(),
  primary key (room_id, user_id)
);

create table if not exists public.room_message_receipts (
  room_id uuid not null references public.rooms(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  last_read_at timestamptz not null default now(),
  primary key (room_id, user_id)
);

alter table public.room_typing enable row level security;
alter table public.room_message_receipts enable row level security;
grant select on public.room_typing to authenticated;
grant select on public.room_message_receipts to authenticated;

drop policy if exists "room members can view typing state" on public.room_typing;
create policy "room members can view typing state"
on public.room_typing for select to authenticated
using (exists (
  select 1 from public.room_members rm
  where rm.room_id = room_typing.room_id and rm.user_id = (select auth.uid())
));

drop policy if exists "room members can view read receipts" on public.room_message_receipts;
create policy "room members can view read receipts"
on public.room_message_receipts for select to authenticated
using (exists (
  select 1 from public.room_members rm
  where rm.room_id = room_message_receipts.room_id and rm.user_id = (select auth.uid())
));

create or replace function public.set_room_typing(p_room_id uuid, p_is_typing boolean)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, public, auth
as $function$
declare
  v_user_id uuid := auth.uid();
begin
  if v_user_id is null then raise exception 'Authentication required'; end if;
  if not exists (
    select 1 from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.room_id = p_room_id and rm.user_id = v_user_id
      and r.last_activity_at > now() - interval '1 hour'
  ) then raise exception 'Room membership is missing or expired'; end if;

  if coalesce(p_is_typing, false) then
    insert into public.room_typing(room_id, user_id, last_typing_at)
    values (p_room_id, v_user_id, now())
    on conflict (room_id, user_id) do update set last_typing_at = excluded.last_typing_at;
  else
    update public.room_typing
    set last_typing_at = now() - interval '10 seconds'
    where room_id = p_room_id and user_id = v_user_id;
  end if;
  return true;
end;
$function$;

create or replace function public.other_room_member_is_typing(p_room_id uuid)
returns boolean
language plpgsql
stable
security definer
set search_path = pg_catalog, public, auth
as $function$
declare
  v_user_id uuid := auth.uid();
begin
  if v_user_id is null then raise exception 'Authentication required'; end if;
  if not exists (
    select 1 from public.room_members rm
    where rm.room_id = p_room_id and rm.user_id = v_user_id
  ) then raise exception 'Room membership is missing'; end if;
  return exists (
    select 1 from public.room_typing t
    where t.room_id = p_room_id and t.user_id <> v_user_id
      and t.last_typing_at > now() - interval '4 seconds'
  );
end;
$function$;

create or replace function public.mark_room_messages_seen(p_room_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, public, auth
as $function$
declare
  v_user_id uuid := auth.uid();
begin
  if v_user_id is null then raise exception 'Authentication required'; end if;
  if not exists (
    select 1 from public.room_members rm
    where rm.room_id = p_room_id and rm.user_id = v_user_id
  ) then raise exception 'Room membership is missing'; end if;
  insert into public.room_message_receipts as current_receipt(room_id, user_id, last_read_at)
  values (p_room_id, v_user_id, now())
  on conflict (room_id, user_id) do update
    set last_read_at = greatest(current_receipt.last_read_at, excluded.last_read_at);
  return true;
end;
$function$;

create or replace function public.get_other_room_member_read_at(p_room_id uuid)
returns timestamptz
language plpgsql
stable
security definer
set search_path = pg_catalog, public, auth
as $function$
declare
  v_user_id uuid := auth.uid();
  v_read_at timestamptz;
begin
  if v_user_id is null then raise exception 'Authentication required'; end if;
  if not exists (
    select 1 from public.room_members rm
    where rm.room_id = p_room_id and rm.user_id = v_user_id
  ) then raise exception 'Room membership is missing'; end if;
  select max(receipt.last_read_at) into v_read_at
  from public.room_message_receipts receipt
  where receipt.room_id = p_room_id and receipt.user_id <> v_user_id;
  return v_read_at;
end;
$function$;

revoke all on function public.set_room_typing(uuid, boolean) from public, anon;
revoke all on function public.other_room_member_is_typing(uuid) from public, anon;
revoke all on function public.mark_room_messages_seen(uuid) from public, anon;
revoke all on function public.get_other_room_member_read_at(uuid) from public, anon;
grant execute on function public.set_room_typing(uuid, boolean) to authenticated;
grant execute on function public.other_room_member_is_typing(uuid) to authenticated;
grant execute on function public.mark_room_messages_seen(uuid) to authenticated;
grant execute on function public.get_other_room_member_read_at(uuid) to authenticated;

do $publication$
begin
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'room_typing'
  ) then
    alter publication supabase_realtime add table public.room_typing;
  end if;
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'room_message_receipts'
  ) then
    alter publication supabase_realtime add table public.room_message_receipts;
  end if;
end;
$publication$;
