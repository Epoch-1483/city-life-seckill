ALTER TABLE tb_voucher_order
ADD UNIQUE KEY uk_user_voucher (user_id, voucher_id);

ALTER TABLE tb_follow
ADD UNIQUE KEY uk_user_follow (user_id, follow_user_id);
