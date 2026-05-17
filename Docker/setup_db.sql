
CREATE TABLE users (
    id SERIAL PRIMARY KEY,
    name VARCHAR(100),
    email VARCHAR(100),
    age INTEGER,
    created_at TIMESTAMP DEFAULT NOW()
);

CREATE TABLE orders (
    id SERIAL PRIMARY KEY,
    user_id INTEGER REFERENCES users(id),
    total DECIMAL(10,2),
    status VARCHAR(50),
    created_at TIMESTAMP DEFAULT NOW()
);

INSERT INTO users (name, email, age)
SELECT 
    'User ' || i,
    'user' || i || '@example.com',
    20 + (i % 60)
FROM generate_series(1, 100) i;

INSERT INTO orders (user_id, total, status)
SELECT 
    1 + (i % 100),
    10 + (random() * 190)::DECIMAL(10,2),
    CASE WHEN random() < 0.7 THEN 'completed' ELSE 'pending' END
FROM generate_series(1, 500) i;

CREATE INDEX idx_users_age ON users(age);
CREATE INDEX idx_orders_user_id ON orders(user_id);
CREATE INDEX idx_orders_status ON orders(status);