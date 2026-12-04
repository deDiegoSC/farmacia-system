-- =====================================================================
-- V4: Seguridad RBAC por permiso granular, Refresh Tokens y bloqueo login
-- =====================================================================

ALTER TABLE users
  ADD COLUMN IF NOT EXISTS failed_login_attempts SMALLINT NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS login_locked_until TIMESTAMPTZ;

CREATE TABLE permissions (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  code VARCHAR(50) NOT NULL UNIQUE,
  description TEXT NOT NULL
);

CREATE TABLE role_permissions (
  role_id BIGINT NOT NULL REFERENCES roles(id),
  permission_id BIGINT NOT NULL REFERENCES permissions(id),
  PRIMARY KEY (role_id, permission_id)
);

CREATE TABLE refresh_tokens (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id BIGINT NOT NULL REFERENCES users(id),
  token_hash CHAR(64) NOT NULL UNIQUE,
  expires_at TIMESTAMPTZ NOT NULL,
  revoked_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id) WHERE revoked_at IS NULL;

-- 14 Permisos granulares (skill security-and-audit #2)
INSERT INTO permissions (code, description) VALUES
  ('POS_SELL', 'Cobrar ventas y emitir comprobantes en POS'),
  ('POS_ORDER', 'Generar y consultar pedidos de preventa'),
  ('POS_VOID_SALE', 'Emitir Notas de Credito y anular ventas confirmadas'),
  ('POS_DISCOUNT_OVERRIDE', 'Autorizar descuentos por encima del tope'),
  ('CASH_SESSION_MANAGE', 'Abrir, arquear y cerrar turnos de caja'),
  ('INVENTORY_READ', 'Consultar stock, lotes FEFO, traslados y conteos'),
  ('INVENTORY_ADJUST', 'Registrar ingresos/salidas de inventario y aplicar conteos ciegos'),
  ('INVENTORY_TRANSFER', 'Crear, recibir y anular transferencias entre almacenes'),
  ('PURCHASES_MANAGE', 'Registrar compras a proveedor y recalcular COSP'),
  ('CATALOG_READ', 'Consultar catalogo farmaceutico y maestro de clientes'),
  ('CATALOG_WRITE', 'Crear y editar productos en el catalogo'),
  ('REPORTS_VIEW', 'Consultar Kardex, Semaforo, Psicotropicos e Invariantes'),
  ('SUNAT_MANAGE', 'Gestionar bandeja SUNAT/OSE, XML UBL 2.1 y resumenes'),
  ('USERS_ADMIN', 'Administrar usuarios, roles y activacion de cuentas');

-- Asignacion por rol
-- ADMIN: todos los permisos
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r CROSS JOIN permissions p WHERE r.code = 'ADMIN';

-- QF: todos excepto USERS_ADMIN
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code <> 'USERS_ADMIN' WHERE r.code = 'QF';

-- CAJERO
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
  'POS_SELL', 'POS_ORDER', 'CASH_SESSION_MANAGE', 'INVENTORY_READ', 'CATALOG_READ', 'REPORTS_VIEW'
) WHERE r.code = 'CAJERO';

-- VENDEDOR
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
  'POS_ORDER', 'INVENTORY_READ', 'CATALOG_READ'
) WHERE r.code = 'VENDEDOR';

-- ALMACEN
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
  'INVENTORY_READ', 'INVENTORY_ADJUST', 'INVENTORY_TRANSFER', 'PURCHASES_MANAGE', 'CATALOG_READ', 'REPORTS_VIEW'
) WHERE r.code = 'ALMACEN';

-- Usuario demo almacen1 para probar los 5 roles
INSERT INTO users (username, password_hash, supervisor_pin_hash, full_name, dni, default_branch_id)
VALUES ('almacen1', 'PENDING_ARGON2', NULL, 'Almacenero Principal', '40000005', 1)
ON CONFLICT (username) DO NOTHING;

INSERT INTO user_roles (user_id, role_id)
SELECT u.id, r.id
FROM users u
JOIN roles r ON r.code = 'ALMACEN'
WHERE u.username = 'almacen1'
ON CONFLICT DO NOTHING;
