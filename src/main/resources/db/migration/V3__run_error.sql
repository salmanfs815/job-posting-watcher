-- Why a run died before it could do any work (a short category, never a raw exception message,
-- which could contain hosts or user names). Null for every run that started normally.
ALTER TABLE run ADD COLUMN error text;
