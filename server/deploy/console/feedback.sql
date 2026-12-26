-- Run schema.sql as database owner before applying these production grants.
BEGIN;
ALTER TABLE public.campus_feedback OWNER TO gdmu_owner;
ALTER TABLE public.campus_feedback_files OWNER TO gdmu_owner;
ALTER TABLE public.campus_feedback_chunks OWNER TO gdmu_owner;
REVOKE ALL ON public.campus_feedback,public.campus_feedback_files,public.campus_feedback_chunks FROM PUBLIC,campus,gdmu_console;
GRANT INSERT(id,kind,message,contact,version,bytes) ON public.campus_feedback TO campus;
GRANT INSERT ON public.campus_feedback_files,public.campus_feedback_chunks TO campus;
GRANT SELECT,UPDATE(state,note,changed,revision),DELETE ON public.campus_feedback TO gdmu_console;
GRANT SELECT ON public.campus_feedback_files,public.campus_feedback_chunks TO gdmu_console;

-- Includes closed and archived tickets. Administrators can explicitly delete a ticket with its files.
CREATE OR REPLACE FUNCTION control.feedback_capacity() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $body$
DECLARE used bigint; items bigint;
BEGIN
 PERFORM pg_advisory_xact_lock(81951943);
 SELECT COALESCE(sum(bytes),0),count(*) INTO used,items FROM public.campus_feedback;
 IF used > 2000000000 OR items > 50000 THEN
   RAISE EXCEPTION 'feedback capacity reached' USING ERRCODE='P5400';
 END IF;
 RETURN NEW;
END $body$;
REVOKE ALL ON FUNCTION control.feedback_capacity() FROM PUBLIC,campus,gdmu_console;
DROP TRIGGER IF EXISTS feedback_capacity ON public.campus_feedback;
CREATE TRIGGER feedback_capacity AFTER INSERT ON public.campus_feedback
 FOR EACH ROW EXECUTE FUNCTION control.feedback_capacity();
COMMIT;
