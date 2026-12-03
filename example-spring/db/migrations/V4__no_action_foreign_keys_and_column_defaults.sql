-- entkt migration V4
-- DropForeignKey: friendships.requester_id [fk_friendships_requester_id]
-- DropForeignKey: friendships.recipient_id [fk_friendships_recipient_id]
-- DropForeignKey: posts.author_id [fk_posts_author_id]
-- AddForeignKey: friendships.requester_id -> users.id
-- AddForeignKey: friendships.recipient_id -> users.id
-- AddForeignKey: posts.author_id -> users.id
-- SetColumnDefault: posts.published DEFAULT false
-- SetColumnDefault: users.active DEFAULT true

ALTER TABLE "friendships" DROP CONSTRAINT "fk_friendships_requester_id";
ALTER TABLE "friendships" ADD CONSTRAINT "fk_friendships_requester_id" FOREIGN KEY ("requester_id") REFERENCES "users" ("id") ON DELETE NO ACTION;
ALTER TABLE "friendships" DROP CONSTRAINT "fk_friendships_recipient_id";
ALTER TABLE "friendships" ADD CONSTRAINT "fk_friendships_recipient_id" FOREIGN KEY ("recipient_id") REFERENCES "users" ("id") ON DELETE NO ACTION;
ALTER TABLE "posts" DROP CONSTRAINT "fk_posts_author_id";
ALTER TABLE "posts" ADD CONSTRAINT "fk_posts_author_id" FOREIGN KEY ("author_id") REFERENCES "users" ("id") ON DELETE NO ACTION;
ALTER TABLE "posts" ALTER COLUMN "published" SET DEFAULT false;
ALTER TABLE "users" ALTER COLUMN "active" SET DEFAULT true;
