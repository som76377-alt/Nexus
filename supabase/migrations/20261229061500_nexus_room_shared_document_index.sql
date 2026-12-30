-- Cover the updated_by foreign key on the private room document state table.
create index if not exists room_shared_documents_updated_by_idx
  on public.room_shared_documents(updated_by);
