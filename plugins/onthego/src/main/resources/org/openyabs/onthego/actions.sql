-- The actions the pages of YaBS on the go may run (table otg_actions).
-- A block starts with "-- name: <action>"; "-- needs: <table>" sets it up only
-- if the table exists. Parameters: :name (from the page), :user_id (the user of
-- the access), :today, :nextid_<table>. Several statements: ";" at the line end.

-- ---------------------------------------------------------------- warehouse
-- name: warehouse_locations
-- needs: warehouse_locations
SELECT id, name FROM warehouse_locations ORDER BY name

-- name: warehouse_find
-- needs: warehouse_moves
SELECT ids AS id, cnumber, cname, measure, stockvalue FROM products
WHERE inttype = 0 AND (cnumber = :code OR ean = :code OR LOWER(cname) LIKE LOWER(:like))
ORDER BY cname

-- name: warehouse_orders
-- needs: warehouse_moves
SELECT i.ids AS id, i.cnumber, i.cname, c.cname AS customer FROM items i
LEFT JOIN contacts c ON c.ids = i.contactsids
WHERE i.inttype = 1 ORDER BY i.ids DESC

-- name: warehouse_out
-- needs: warehouse_moves
INSERT INTO warehouse_moves (id, product_id, location_id, quantity, kind, user_id, item_id, move_date, note, billed)
VALUES (:nextid_warehouse_moves, :product, :location, 0 - :qty, 'OUT', :user_id, :item, :today, :note, 0);
UPDATE products SET stockvalue = COALESCE(stockvalue, 0) - :qty WHERE ids = :product

-- name: warehouse_in
-- needs: warehouse_moves
INSERT INTO warehouse_moves (id, product_id, location_id, quantity, kind, user_id, item_id, move_date, note, billed)
VALUES (:nextid_warehouse_moves, :product, :location, :qty, 'IN', :user_id, 0, :today, :note, 0);
UPDATE products SET stockvalue = COALESCE(stockvalue, 0) + :qty WHERE ids = :product

-- name: warehouse_mine
-- needs: warehouse_moves
SELECT m.move_date, p.cname AS product, m.quantity, l.name AS location, i.cnumber AS item FROM warehouse_moves m
LEFT JOIN products p ON p.ids = m.product_id
LEFT JOIN warehouse_locations l ON l.id = m.location_id
LEFT JOIN items i ON i.ids = m.item_id
WHERE m.user_id = :user_id ORDER BY m.id DESC

-- ---------------------------------------------------------------- project times
-- name: time_projects
-- needs: pt_entries
SELECT p.id, p.name FROM pt_projects p
WHERE p.closed = 0 AND (p.id IN (SELECT project_id FROM pt_members WHERE user_id = :user_id)
  OR NOT EXISTS (SELECT 1 FROM pt_members m WHERE m.project_id = p.id))
ORDER BY p.name

-- name: time_add
-- needs: pt_entries
INSERT INTO pt_entries (id, project_id, user_id, work_date, hours, activity, billed)
SELECT :nextid_pt_entries, p.id, :user_id, :date, :hours, :activity, 0 FROM pt_projects p
WHERE p.id = :project AND p.closed = 0 AND (p.id IN (SELECT project_id FROM pt_members WHERE user_id = :user_id)
  OR NOT EXISTS (SELECT 1 FROM pt_members m WHERE m.project_id = p.id))

-- name: time_mine
-- needs: pt_entries
SELECT e.work_date, p.name AS project, e.hours, e.activity FROM pt_entries e
LEFT JOIN pt_projects p ON p.id = e.project_id
WHERE e.user_id = :user_id ORDER BY e.work_date DESC, e.id DESC
