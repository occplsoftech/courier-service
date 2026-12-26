-- The name the postal directory knows an area by, kept when the area is renamed: the directory is matched by name, so
-- without it the next pincode save would add the area again under its old name. Null = never renamed.
-- Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns
                  WHERE table_schema = DATABASE() AND table_name = 'master_areas' AND column_name = 'postal_name');
SET @ddl := IF(@missing, 'ALTER TABLE master_areas ADD COLUMN postal_name VARCHAR(150) NULL', 'DO 0');
PREPARE add_column FROM @ddl;
EXECUTE add_column;
DEALLOCATE PREPARE add_column;
