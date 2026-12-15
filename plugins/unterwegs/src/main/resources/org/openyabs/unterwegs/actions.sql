-- The actions the pages of YaBS unterwegs may run (table ug_actions).
-- A block starts with "-- name: <action>"; "-- needs: <table>" sets it up only
-- if the table exists. Parameters: :name (from the page), :user_id (the user of
-- the access), :today, :nextid_<table>. Several statements: ";" at the line end.

-- ---------------------------------------------------------------- warehouse
-- name: lager_locations
-- needs: lager_locations
SELECT id, name FROM lager_locations ORDER BY name

-- name: lager_find
-- needs: lager_moves
SELECT ids AS id, cnumber, cname, measure, stockvalue FROM products
WHERE inttype = 0 AND (cnumber = :code OR ean = :code OR LOWER(cname) LIKE LOWER(:like))
ORDER BY cname

-- name: lager_orders
-- needs: lager_moves
SELECT i.ids AS id, i.cnumber, i.cname, c.cname AS customer FROM items i
LEFT JOIN contacts c ON c.ids = i.contactsids
WHERE i.inttype = 1 ORDER BY i.ids DESC

-- name: lager_out
-- needs: lager_moves
INSERT INTO lager_moves (id, product_id, location_id, quantity, kind, user_id, item_id, move_date, note, billed)
VALUES (:nextid_lager_moves, :product, :location, 0 - :qty, 'OUT', :user_id, :item, :today, :note, 0);
UPDATE products SET stockvalue = COALESCE(stockvalue, 0) - :qty WHERE ids = :product

-- name: lager_in
-- needs: lager_moves
INSERT INTO lager_moves (id, product_id, location_id, quantity, kind, user_id, item_id, move_date, note, billed)
VALUES (:nextid_lager_moves, :product, :location, :qty, 'IN', :user_id, 0, :today, :note, 0);
UPDATE products SET stockvalue = COALESCE(stockvalue, 0) + :qty WHERE ids = :product

-- name: lager_mine
-- needs: lager_moves
SELECT m.move_date, p.cname AS product, m.quantity, l.name AS location, i.cnumber AS item FROM lager_moves m
LEFT JOIN products p ON p.ids = m.product_id
LEFT JOIN lager_locations l ON l.id = m.location_id
LEFT JOIN items i ON i.ids = m.item_id
WHERE m.user_id = :user_id ORDER BY m.id DESC

-- ---------------------------------------------------------------- project times
-- name: zeit_projects
-- needs: pz_entries
SELECT p.id, p.name FROM pz_projects p
WHERE p.closed = 0 AND (p.id IN (SELECT project_id FROM pz_members WHERE user_id = :user_id)
  OR NOT EXISTS (SELECT 1 FROM pz_members m WHERE m.project_id = p.id))
ORDER BY p.name

-- name: zeit_add
-- needs: pz_entries
INSERT INTO pz_entries (id, project_id, user_id, work_date, hours, activity, billed)
SELECT :nextid_pz_entries, p.id, :user_id, :date, :hours, :activity, 0 FROM pz_projects p
WHERE p.id = :project AND p.closed = 0 AND (p.id IN (SELECT project_id FROM pz_members WHERE user_id = :user_id)
  OR NOT EXISTS (SELECT 1 FROM pz_members m WHERE m.project_id = p.id))

-- name: zeit_mine
-- needs: pz_entries
SELECT e.work_date, p.name AS project, e.hours, e.activity FROM pz_entries e
LEFT JOIN pz_projects p ON p.id = e.project_id
WHERE e.user_id = :user_id ORDER BY e.work_date DESC, e.id DESC
