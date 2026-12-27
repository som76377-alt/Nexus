-- Chat, receipts and playback now use authenticated Postgres Changes for durable
-- invalidation, with client WebSocket Broadcast as a best-effort chat fast path.
-- The database Broadcast triggers below depend on realtime.messages daily partitions.
-- When the project has no active Realtime clients, those partitions can be absent and
-- realtime.send() emits WarnSendingBroadcastMessage on every write. Remove this
-- redundant path; the public tables and their RLS policies remain authoritative.

drop trigger if exists room_messages_broadcast_invalidation on public.room_messages;
drop trigger if exists room_message_receipts_broadcast_invalidation on public.room_message_receipts;
drop trigger if exists room_playback_broadcast on public.room_playback;

-- Keep the legacy RPC safe if an older client still calls it: persist the row only.
create or replace function public.send_room_message(
  p_room_id uuid,
  p_body text
)
returns public.room_messages
language plpgsql
security definer
set search_path = pg_catalog
as $function$
declare
  v_user_id uuid := auth.uid();
  v_body text := btrim(p_body);
  v_message public.room_messages;
begin
  if v_user_id is null then
    raise exception 'Authentication required';
  end if;
  if p_room_id is null then
    raise exception 'Room ID is required';
  end if;
  if v_body is null or char_length(v_body) < 1 or char_length(v_body) > 2000 then
    raise exception 'Messages must contain 1-2000 characters';
  end if;

  if not exists (
    select 1
    from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.room_id = p_room_id
      and rm.user_id = v_user_id
      and r.last_activity_at > pg_catalog.now() - interval '1 hour'
  ) then
    raise exception 'Room membership is missing or expired';
  end if;

  insert into public.room_messages (room_id, sender_id, body)
  values (p_room_id, v_user_id, v_body)
  returning * into v_message;

  return v_message;
end;
$function$;

revoke all on function public.send_room_message(uuid, text) from public, anon;
grant execute on function public.send_room_message(uuid, text) to authenticated;
