-- Nexus room chat broadcast payload v2 (manual SQL; NOT applied by the assistant).
-- Replaces only private.broadcast_room_message_invalidation().
-- The event remains on the existing private topic nexus-room-<room_id> with
-- realtime.send(..., is_private => true); delivery remains restricted to members
-- authorized on that existing private topic.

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
      'id', new.id,
      'sender_id', new.sender_id,
      'body', new.body,
      'created_at', new.created_at
    ),
    'chat_invalidated',
    'nexus-room-' || new.room_id::text,
    true
  );
  return new;
end;
$function$;

-- Rollback: execute this function replacement to restore the previous body exactly.
-- No trigger, policy, grant, table, or other function is changed by this script.
--
-- create or replace function private.broadcast_room_message_invalidation()
-- returns trigger
-- language plpgsql
-- security definer
-- set search_path = pg_catalog
-- as $function$
-- begin
--   perform realtime.send(
--     pg_catalog.jsonb_build_object(
--       'room_id', new.room_id,
--       'message_id', new.id,
--       'created_at', new.created_at
--     ),
--     'chat_invalidated',
--     'nexus-room-' || new.room_id::text,
--     true
--   );
--   return new;
-- end;
-- $function$;
