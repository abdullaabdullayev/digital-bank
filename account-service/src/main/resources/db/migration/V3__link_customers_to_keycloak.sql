-- Links a customer to their Keycloak user (the token "sub" claim) so customers can see only their own data.
alter table customers add column keycloak_user_id varchar(64);
alter table customers add constraint uq_customers_keycloak_user unique (keycloak_user_id);
