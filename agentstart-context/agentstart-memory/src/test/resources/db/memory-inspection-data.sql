DELETE FROM goodle_memories;

INSERT INTO goodle_memories
(id, tenant_id, owner_id, tier, role, content, conversation_id, source_conversation_id,
 source_app_id, expires_at, deleted, updated_at) VALUES
('1','a','u_1','CONVERSATION','USER','高铁 50%','c',null,'app',null,false,'2024-01-01'),
('2','a','u_1','SHORT_TERM','USER','高铁 50%','c',null,'app','2999-01-01',false,'2024-01-02'),
('3','a','u_1','LONG_TERM','FACT','偏好高铁',null,'c','app',null,false,'2024-01-03'),
('4','a','u_1','LONG_TERM','FACT','缺少原文',null,'c2','app',null,false,'2024-01-04'),
('5','a','u_1','SHORT_TERM','USER','缺少过期时间','c',null,'app',null,false,'2024-01-05'),
('6','a','u_1','SHORT_TERM','USER','过期','c',null,'app','2000-01-01',false,'2024-01-06'),
('7','a','u_1','LONG_TERM','FACT','删除',null,null,'app',null,true,'2024-01-07'),
('8','b','u_1','CONVERSATION','USER','其他租户','c2',null,'app',null,false,'2024-01-08'),
('9','a','ux1','CONVERSATION','USER','其他用户','c2',null,'app',null,false,'2024-01-09'),
('10','b','bob','LONG_TERM','FACT','其他租户',null,null,'app',null,false,'2024-01-10');
