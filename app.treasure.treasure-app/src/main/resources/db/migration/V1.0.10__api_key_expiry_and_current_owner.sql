-- An API key used to be good for ever and to act with a copy of the roles its
-- owner had on the day it was created. Three changes bound it:
--
-- McpToken.expiresAt: an optional expiry chosen when the key is created. Null,
-- which every existing key gets, means it does not expire.
--
-- Member.admin: whether the member's last sign-in carried the admin role. Roles
-- come from the login and were stored nowhere else, which is why a key kept its
-- own copy; a key now acts with what its owner is today, so the copy
-- (McpToken.roles) goes away. The version of the app before this migration
-- still maps that column and does not start without it.
--
-- Member.lastSignInAt: when the member last used the web app with a login. A
-- key is accepted only while that is recent enough
-- (treasure.api-keys.sign-in-max-age): someone who can no longer sign in, for
-- example because the account was disabled at the identity provider, loses
-- their keys once that time has passed, and Member.admin is never older than
-- it either.
--
-- The owners of the existing admin keys are marked as admins who signed in at
-- the time of this migration, so the keys in use keep working for one full
-- period instead of stopping with the deployment. Keys without the admin role
-- were already refused.

alter table McpToken add column expiresAt timestamp(6);

alter table Member add column admin boolean not null default false;
alter table Member add column lastSignInAt timestamp(6) with time zone;

update Member
   set admin = true,
       lastSignInAt = now()
 where id in (select member_id from McpToken where 'admin' = any (string_to_array(roles, ',')));

alter table McpToken drop column roles;
