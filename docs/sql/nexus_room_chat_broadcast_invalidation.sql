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
-- drop trigger if exists room_messages_broadcast_invalidation on public.room_messages;
-- drop trigger if exists room_message_receipts_broadcast_invalidation on public.room_message_receipts;
-- drop function if exists private.broadcast_room_message_invalidation();
-- drop function if exists private.broadcast_room_receipt_invalidation();
-- commit;
