-- When the board was last read in full and completely. Conditional requests are sent only while
-- this is recent. Null for existing rows: ETags saved so far may come from incomplete fetches, so
-- each board is read in full once before they are trusted.
ALTER TABLE watch_target_state ADD COLUMN last_full_fetch_at timestamptz;
