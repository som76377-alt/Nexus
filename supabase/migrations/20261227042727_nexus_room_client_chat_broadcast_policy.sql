create policy "Nexus room members can send chat invalidations"
on realtime.messages
for insert
to authenticated
with check (
  extension = 'broadcast'
  and event = 'chat_invalidated'
  and exists (
    select 1
    from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.user_id = (select auth.uid())
      and (select realtime.topic()) = 'nexus-room-' || rm.room_id::text
      and r.last_activity_at > (now() - interval '1 hour')
  )
);
