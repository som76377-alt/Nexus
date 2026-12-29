-- Private, room-scoped shared PDF storage and durable reader position.
-- This migration is forward-only; it does not alter existing room/chat/playback policies.

create table if not exists public.room_shared_documents (
  room_id uuid primary key references public.rooms(id) on delete cascade,
  document_id uuid not null unique,
  object_path text not null unique,
  display_name text not null check (length(display_name) between 1 and 180),
  size_bytes bigint not null check (size_bytes between 1 and 104857600),
  sha256 text not null check (sha256 ~ '^[0-9a-f]{64}$'),
  current_page integer not null default 1 check (current_page >= 1),
  revision bigint not null default 1 check (revision >= 1),
  updated_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint room_shared_documents_path_matches_room
    check (split_part(object_path, '/', 1) = room_id::text)
);

alter table public.room_shared_documents enable row level security;

grant select, insert, update on public.room_shared_documents to authenticated;

create policy "room members can read shared document state"
on public.room_shared_documents
for select
to authenticated
using (
  exists (
    select 1
    from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.room_id = room_shared_documents.room_id
      and rm.user_id = (select auth.uid())
      and r.last_activity_at > now() - interval '1 hour'
  )
);

create policy "room members can publish shared document state"
on public.room_shared_documents
for insert
to authenticated
with check (
  updated_by = (select auth.uid())
  and exists (
    select 1
    from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.room_id = room_shared_documents.room_id
      and rm.user_id = (select auth.uid())
      and r.last_activity_at > now() - interval '1 hour'
  )
);

create policy "room members can update shared document state"
on public.room_shared_documents
for update
to authenticated
using (
  exists (
    select 1
    from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.room_id = room_shared_documents.room_id
      and rm.user_id = (select auth.uid())
      and r.last_activity_at > now() - interval '1 hour'
  )
)
with check (
  updated_by = (select auth.uid())
  and exists (
    select 1
    from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.room_id = room_shared_documents.room_id
      and rm.user_id = (select auth.uid())
      and r.last_activity_at > now() - interval '1 hour'
  )
);

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('nexus-room-pdfs', 'nexus-room-pdfs', false, 104857600, array['application/pdf'])
on conflict (id) do nothing;

create policy "room members can upload shared PDFs"
on storage.objects
for insert
to authenticated
with check (
  bucket_id = 'nexus-room-pdfs'
  and exists (
    select 1
    from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.room_id::text = (storage.foldername(name))[1]
      and rm.user_id = (select auth.uid())
      and r.last_activity_at > now() - interval '1 hour'
  )
);

create policy "room members can read shared PDFs"
on storage.objects
for select
to authenticated
using (
  bucket_id = 'nexus-room-pdfs'
  and exists (
    select 1
    from public.room_members rm
    join public.rooms r on r.id = rm.room_id
    where rm.room_id::text = (storage.foldername(name))[1]
      and rm.user_id = (select auth.uid())
      and r.last_activity_at > now() - interval '1 hour'
  )
);

create or replace function public.publish_room_document_page(
  p_room_id uuid,
  p_document_id uuid,
  p_page integer
)
returns setof public.room_shared_documents
language plpgsql
security invoker
set search_path = ''
as $$
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;
  if p_page < 1 then
    raise exception 'Page number must be positive';
  end if;

  return query
  update public.room_shared_documents d
  set current_page = p_page,
      revision = d.revision + 1,
      updated_by = auth.uid(),
      updated_at = now()
  where d.room_id = p_room_id
    and d.document_id = p_document_id
  returning d.*;
end;
$$;

revoke all on function public.publish_room_document_page(uuid, uuid, integer) from public, anon;
grant execute on function public.publish_room_document_page(uuid, uuid, integer) to authenticated;

do $$
begin
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime'
      and schemaname = 'public'
      and tablename = 'room_shared_documents'
  ) then
    alter publication supabase_realtime add table public.room_shared_documents;
  end if;
end;
$$;
