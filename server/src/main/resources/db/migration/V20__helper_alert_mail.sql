-- Stow schema, version 20 (spec 005 AC-37, AC-38; tasks T-22): how helpers want
-- their alerts, and which alerts they have had an email about.
--
-- helper_connections: email on, browser notifications on, one summary a day
-- instead of each alert at once, and the quiet hours on the user's clock (the
-- same start and end for none). The server writes them for each new connection;
-- those there are now get the defaults of app.stow.domain.helper.AlertSettings.
ALTER TABLE helper_connections
    ADD COLUMN alert_mail    BOOLEAN NOT NULL DEFAULT TRUE AFTER alerts_looked_at,
    ADD COLUMN alert_browser BOOLEAN NOT NULL DEFAULT TRUE AFTER alert_mail,
    ADD COLUMN alert_daily   BOOLEAN NOT NULL DEFAULT FALSE AFTER alert_browser,
    ADD COLUMN quiet_start   TIME    NOT NULL DEFAULT '22:00:00' AFTER alert_daily,
    ADD COLUMN quiet_end     TIME    NOT NULL DEFAULT '07:00:00' AFTER quiet_start;
ALTER TABLE helper_connections
    ALTER COLUMN alert_mail DROP DEFAULT,
    ALTER COLUMN alert_browser DROP DEFAULT,
    ALTER COLUMN alert_daily DROP DEFAULT,
    ALTER COLUMN quiet_start DROP DEFAULT,
    ALTER COLUMN quiet_end DROP DEFAULT;

-- helper_alerts.mailed_at is when the email about the alert was sent, null
-- until then. An open alert without it waits for its email.
ALTER TABLE helper_alerts
    ADD COLUMN mailed_at DATETIME(6) NULL AFTER handled_at;

-- The alerts that are open now were made before there were emails. They count
-- as mailed, so that the upgrade sends no email about old ones. So no
-- connection has anything to mail, and none needs a first job.
UPDATE helper_alerts SET mailed_at = UTC_TIMESTAMP(6) WHERE closed_at IS NULL AND handled_at IS NULL;
