-- Owner migration, after access.sql. Raw meter samples are always retained.
\set ON_ERROR_STOP on
BEGIN;
CREATE OR REPLACE FUNCTION utility.storey(n text) RETURNS integer
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
 SELECT CASE
  WHEN n ~ '^[0-9]{1,2}楼[A-Za-z]?[0-9]+(-[0-9]+)?$' THEN split_part(n,'楼',1)::int
  WHEN n ~ '栋[1-9][0-9]{2,3}$' THEN substring(n from '栋([1-9][0-9]?)[0-9]{2}$')::int
  WHEN n ~ '^[1-9][0-9]{2,3}$' THEN left(n,length(n)-2)::int
  ELSE 0 END
$$;
CREATE OR REPLACE VIEW utility.address AS
 SELECT id,campus_id,campus,building_id,building,project,active,name,
  regexp_replace(building,'-空调电表$','') AS block,
  utility.storey(name) AS floor,
  CASE WHEN name ~ '^[0-9]{1,2}楼[0-9]{5}-[0-9]{3}$' AND building ~ '^[0-9]{2}号公寓'
       THEN split_part(name,'楼',1)||'楼'||right(name,7)
       ELSE regexp_replace(name,'楼K','楼') END AS dwelling
 FROM utility.rooms WHERE utility.residential(name);
CREATE TABLE IF NOT EXISTS utility.floor_bins (
 slot timestamptz NOT NULL, campus_id bigint NOT NULL, block text NOT NULL, floor int NOT NULL,
 samples int NOT NULL, compared int NOT NULL, power numeric NOT NULL, water numeric NOT NULL,
 dp numeric NOT NULL,dw numeric NOT NULL,PRIMARY KEY(slot,campus_id,block,floor)
);
CREATE INDEX IF NOT EXISTS utility_floor_scope ON utility.floor_bins(campus_id,block,floor,slot);
-- A dedicated AC meter can report a placeholder zero for water and vice
-- versa. Keep it in points, but aggregate only the applicable measurements.
CREATE OR REPLACE FUNCTION utility.add_to_chart() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
 INSERT INTO utility.floor_bins AS f(slot,campus_id,block,floor,samples,compared,power,water,dp,dw,np,nw,cp,cw)
 SELECT date_bin('30 min',NEW.at,timestamptz '2000-01-01 00:00+00'),campus_id,block,floor,
        1,(NEW.dp IS NOT NULL)::int,
        CASE WHEN project LIKE '%电%' THEN NEW.power ELSE 0 END,CASE WHEN project LIKE '%水%' THEN NEW.water ELSE 0 END,
        CASE WHEN project LIKE '%电%' THEN coalesce(NEW.dp,0) ELSE 0 END,CASE WHEN project LIKE '%水%' THEN coalesce(NEW.dw,0) ELSE 0 END,
        (project LIKE '%电%')::int,(project LIKE '%水%')::int,
        (project LIKE '%电%' AND NEW.dp IS NOT NULL)::int,(project LIKE '%水%' AND NEW.dw IS NOT NULL)::int
 FROM utility.address WHERE id=NEW.room
 ON CONFLICT(slot,campus_id,block,floor) DO UPDATE SET
    samples=f.samples+1, compared=f.compared+excluded.compared, power=f.power+excluded.power,
    water=f.water+excluded.water, dp=f.dp+excluded.dp,dw=f.dw+excluded.dw,
    np=f.np+excluded.np,nw=f.nw+excluded.nw,cp=f.cp+excluded.cp,cw=f.cw+excluded.cw;
 RETURN NEW;
END $$;
-- On first install, close the gap between the import and the trigger. Re-running
-- the migration must not scan years of history or double the counters.
DO $$
BEGIN
 IF NOT EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid='utility.floor_bins'::regclass AND attname='np' AND NOT attisdropped) THEN
  LOCK TABLE utility.points IN SHARE ROW EXCLUSIVE MODE;
  ALTER TABLE utility.floor_bins ADD COLUMN np int NOT NULL DEFAULT 0, ADD COLUMN nw int NOT NULL DEFAULT 0,
   ADD COLUMN cp int NOT NULL DEFAULT 0, ADD COLUMN cw int NOT NULL DEFAULT 0;
  INSERT INTO utility.floor_bins(slot,campus_id,block,floor,samples,compared,power,water,dp,dw,np,nw,cp,cw)
  SELECT date_bin('30 min',p.at,timestamptz '2000-01-01 00:00+00'),a.campus_id,a.block,a.floor,
         count(*),count(p.dp),coalesce(sum(p.power) FILTER(WHERE a.project LIKE '%电%'),0),
         coalesce(sum(p.water) FILTER(WHERE a.project LIKE '%水%'),0),
         coalesce(sum(p.dp) FILTER(WHERE a.project LIKE '%电%'),0),coalesce(sum(p.dw) FILTER(WHERE a.project LIKE '%水%'),0),
         count(*) FILTER(WHERE a.project LIKE '%电%'),count(*) FILTER(WHERE a.project LIKE '%水%'),
         count(p.dp) FILTER(WHERE a.project LIKE '%电%'),count(p.dw) FILTER(WHERE a.project LIKE '%水%')
  FROM utility.points p JOIN utility.address a ON a.id=p.room WHERE p.outcome='ok'
  GROUP BY 1,2,3,4
  ON CONFLICT(slot,campus_id,block,floor) DO UPDATE SET
   samples=excluded.samples,compared=excluded.compared,power=excluded.power,water=excluded.water,
   dp=excluded.dp,dw=excluded.dw,np=excluded.np,nw=excluded.nw,cp=excluded.cp,cw=excluded.cw;
 END IF;
 IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgrelid='utility.points'::regclass AND tgname='utility_chart') THEN
  CREATE TRIGGER utility_chart AFTER INSERT ON utility.points FOR EACH ROW
    WHEN (NEW.outcome='ok') EXECUTE FUNCTION utility.add_to_chart();
 END IF;
END $$;
REVOKE ALL ON FUNCTION utility.add_to_chart(),utility.residential(text),utility.storey(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION utility.residential(text),utility.storey(text) TO gdmu_console,gdmu_utility;
GRANT SELECT ON utility.address,utility.floor_bins TO gdmu_console;
COMMIT;
