-- Supabase Realtime's authorization probe inserts a temporary row with
-- topic + extension, but leaves event NULL. Event-specific INSERT policies
-- therefore reject every client-originated Broadcast before it can be sent.
-- Keep the authorization scoped to an authenticated member of the active room
-- and the exact private room topic; do not predicate this policy on event.
drop policy if exists "Nexus room members can send chat invalidations"
  on realtime.messages;

create policy "Nexus room members can send chat invalidations"
  on realtime.messages
  for insert
  to authenticated
  with check (
    extension = 'broadcast'
    and exists (
      select 1
      from public.room_members rm
      join public.rooms r on r.id = rm.room_id
      where rm.user_id = (select auth.uid())
        and (select realtime.topic()) = 'nexus-room-' || rm.room_id::text
        and r.last_activity_at > now() - interval '1 hour'
    )
  );
