-- Nexus room chat invalidation broadcasts (manual, additive change).
-- Target project region: ap-south-1 (Mumbai).
-- This script is intentionally NOT applied by the assistant.
--
-- Existing Postgres Changes subscriptions remain enabled as a compatibility fallback.
-- Broadcast payloads contain identifiers/timestamps only; clients fetch message and
-- receipt details through the existing authenticated, membership-protected REST paths.

begin;

create or replace function private.broadcast_room_message_invalidation()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog
as $function$
begin
  perform realtime.send(
    pg_catalog.jsonb_build_object(
      'room_id', new.room_id,
      'message_id', new.id,
      'created_at', new.created_at
    ),
    'chat_invalidated',
    'nexus-room-' || new.room_id::text,
    true
  );
  return new;
end;
$function$;

create or replace function private.broadcast_room_receipt_invalidation()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog
as $function$
begin
  if tg_op = 'UPDATE' and new.last_read_at is not distinct from old.last_read_at then
    return new;
  end if;

  perform realtime.send(
    pg_catalog.jsonb_build_object(
      'room_id', new.room_id,
      'user_id', new.user_id,
      'last_read_at', new.last_read_at
    ),
    'chat_receipt_invalidated',
    'nexus-room-' || new.room_id::text,
    true
  );
  return new;
end;
$function$;

-- Ephemeral typing is emitted server-side through a membership-checked RPC.
-- This avoids requiring clients to write directly to realtime.messages.
create or replace function public.broadcast_room_typing(
  p_room_id uuid,
  p_is_typing boolean
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog
as $function$
declare
  v_user_id uuid := auth.uid();
begin
  if v_user_id is null then
    raise exception 'Authentication required';
  end if;
  if not exists (
    select 1
    from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.room_id = p_room_id
      and rm.user_id = v_user_id
      and r.last_activity_at > now() - interval '1 hour'
  ) then
    raise exception 'Room membership is missing or expired';
  end if;

  perform realtime.send(
    pg_catalog.jsonb_build_object(
      'user_id', v_user_id,
      'is_typing', coalesce(p_is_typing, false)
    ),
    'typing',
    'nexus-room-' || p_room_id::text,
    true
  );
  return true;
end;
$function$;

revoke all on function public.broadcast_room_typing(uuid, boolean)
  from public, anon;
grant execute on function public.broadcast_room_typing(uuid, boolean)
  to authenticated;

revoke all on function private.broadcast_room_message_invalidation()
  from public, anon, authenticated;
revoke all on function private.broadcast_room_receipt_invalidation()
  from public, anon, authenticated;

drop trigger if exists room_messages_broadcast_invalidation on public.room_messages;
create trigger room_messages_broadcast_invalidation
after insert on public.room_messages
for each row
execute function private.broadcast_room_message_invalidation();

drop trigger if exists room_message_receipts_broadcast_invalidation on public.room_message_receipts;
create trigger room_message_receipts_broadcast_invalidation
after insert or update on public.room_message_receipts
for each row
execute function private.broadcast_room_receipt_invalidation();

commit;

-- Rollback (run separately only if reverting this change):
-- begin;
-- drop function if exists public.broadcast_room_typing(uuid, boolean);
-- drop trigger if exists room_messages_broadcast_invalidation on public.room_messages;
-- drop trigger if exists room_message_receipts_broadcast_invalidation on public.room_message_receipts;
-- drop function if exists private.broadcast_room_message_invalidation();
-- drop function if exists private.broadcast_room_receipt_invalidation();
-- commit;
