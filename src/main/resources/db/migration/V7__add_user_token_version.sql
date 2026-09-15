-- Tăng khi đổi mật khẩu / đổi quyền / khóa tài khoản để thu hồi mọi access + refresh token đã cấp
ALTER TABLE `user` ADD COLUMN `token_version` INT NOT NULL DEFAULT 0;
