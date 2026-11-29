-- 과거 도착 기록 (src/history.js 의 SCHEMA 와 같음)
-- npx wrangler d1 execute ccbus-history --remote --file schema.sql
CREATE TABLE IF NOT EXISTS watch (user TEXT NOT NULL, route TEXT NOT NULL, PRIMARY KEY (user, route));
CREATE TABLE IF NOT EXISTS route_stops (route TEXT PRIMARY KEY, json TEXT NOT NULL, at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS positions (route TEXT PRIMARY KEY, json TEXT NOT NULL, at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS arrival (route TEXT NOT NULL, node TEXT NOT NULL, day TEXT NOT NULL,
  minute INTEGER NOT NULL, vehicle TEXT NOT NULL, PRIMARY KEY (route, node, day, vehicle, minute));
CREATE INDEX IF NOT EXISTS arrival_by_stop ON arrival (route, node, day);
