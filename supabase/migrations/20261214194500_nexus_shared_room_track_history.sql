-- Retain the canonical tracks selected during active shared listening-room sessions.
-- Playback sync continues to use the latest snapshot; this separate table is read-only
-- to clients and is populated only by the server-side playback trigger.

create table if not exists public.room_track_history (
  room_id uuid not null references public.rooms(id) on delete cascade,
  action_id uuid not null,
  revision bigint not null check (revision > 0),
  source_id text not null,
  source_url text not null,
  title text not null,
  artist text,
  played_at timestamptz not null default now(),
  primary key (room_id, action_id),
  constraint room_track_history_youtube_url check (
    lower(split_part(source_url, '://', 1)) = 'https'
    and lower(split_part(split_part(source_url, '://', 2), '/', 1)) in (
      'youtube.com', 'www.youtube.com', 'm.youtube.com',
      'music.youtube.com', 'youtu.be'
    )
  )
);

create index if not exists room_track_history_recent_idx
  on public.room_track_history(room_id, played_at desc);

alter table public.room_track_history enable row level security;
revoke all privileges on table public.room_track_history from public, anon, authenticated;
grant select on table public.room_track_history to authenticated;

drop policy if exists "active room members can view shared track history"
  on public.room_track_history;
create policy "active room members can view shared track history"
  on public.room_track_history
  for select
  to authenticated
  using (
    exists (
      select 1
      from public.room_members rm
      join public.rooms r on r.id = rm.room_id
      where rm.room_id = room_track_history.room_id
        and rm.user_id = (select auth.uid())
        and rm.last_seen_at > now() - interval '1 hour'
        and r.last_activity_at > now() - interval '1 hour'
    )
  );

create or replace function public.record_room_track_history()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog, public
as $function$
begin
  if new.action_type = 'TRACK'
     and (tg_op = 'INSERT' or old.action_id is distinct from new.action_id) then
    insert into public.room_track_history(
      room_id, action_id, revision, source_id, source_url, title, artist, played_at
    ) values (
      new.room_id, new.action_id, new.revision, new.source_id,
      new.source_url, new.title, new.artist, coalesce(new.command_at, now())
    )
    on conflict (room_id, action_id) do nothing;

    -- Keep the shared sequence bounded without changing room playback state.
    delete from public.room_track_history history
    where history.room_id = new.room_id
      and history.played_at < now() - interval '180 days';
  end if;
  return new;
end;
$function$;

drop trigger if exists room_playback_record_track_history on public.room_playback;
create trigger room_playback_record_track_history
after insert or update of action_id, action_type on public.room_playback
for each row execute function public.record_room_track_history();

revoke all on function public.record_room_track_history() from public, anon, authenticated;

notify pgrst, 'reload schema';
