UPDATE customers
SET name = 'Ada Lovelace (updated)', updated_at = NOW()
WHERE id = 1;

INSERT INTO customers (id, name, email)
VALUES (2, 'Grace Hopper', 'grace@example.com');

UPDATE customers
SET name = 'Grace Hopper (updated)', updated_at = NOW()
WHERE id = 2;

DELETE FROM customers
WHERE id = 2;
