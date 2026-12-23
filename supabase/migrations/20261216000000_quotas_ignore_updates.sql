-- A quota limits how many live rows an account has, not what it does with them. "before insert" also runs for an upsert
-- that ends up updating a row, so an account at its limit could no longer change or reorder an existing playlist.
-- Conversely, bringing a deleted row back with an update was not counted.
create or replace function private.limit_live_rows() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
    cap constant bigint := tg_argv[0]::bigint;
    key constant text := tg_argv[1];
    n bigint;
    known boolean;
begin
    if new.deleted then
        return new;
    end if;
    execute format('select count(*) from %I.%I where user_id = $1 and not deleted', tg_table_schema, tg_table_name) into n using new.user_id;
    if n < cap then
        return new;
    end if;
    execute format('select exists (select 1 from %I.%I where user_id = $1 and %I = ($2).%I and not deleted)', tg_table_schema, tg_table_name, key, key)
        into known using new.user_id, new;
    if not known then
        raise exception '% quota reached', tg_table_name using errcode = '54000';
    end if;
    return new;
end;
$$;

drop trigger limit_rows on public.playlists;
drop trigger limit_rows on public.favorites;
create trigger limit_rows before insert on public.playlists for each row execute function private.limit_live_rows('1000', 'id');
create trigger limit_rows before insert on public.favorites for each row execute function private.limit_live_rows('100000', 'track_id');
create trigger limit_revived before update on public.playlists for each row when (old.deleted and not new.deleted)
    execute function private.limit_live_rows('1000', 'id');
create trigger limit_revived before update on public.favorites for each row when (old.deleted and not new.deleted)
    execute function private.limit_live_rows('100000', 'track_id');
