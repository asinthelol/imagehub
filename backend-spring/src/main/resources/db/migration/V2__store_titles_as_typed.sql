-- Replace underscores with spaces in existing image names.
UPDATE image SET name = replace(name, '_', ' ') WHERE name LIKE '%\_%';
