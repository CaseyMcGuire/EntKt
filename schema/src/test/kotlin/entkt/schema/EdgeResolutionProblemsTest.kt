package entkt.schema

import kotlin.test.Test
import kotlin.test.assertEquals

class EdgeResolutionProblemsTest {

    private class Author : EntSchema("authors", clientName = "authors") {
        override val id = EntId.long()
        val articles by hasMany<Article>()
        val biography by hasOne<Biography>()
        val topics by manyToMany<Topic>().throughEntity<AuthorTopic>(AuthorTopic::author, AuthorTopic::topic)
    }

    private class Article : EntSchema("articles", clientName = "articles") {
        override val id = EntId.long()
        val author by belongsTo<Author>("author_id").inverse(Author::articles)
    }

    private class Biography : EntSchema("biographies", clientName = "biographies") {
        override val id = EntId.long()
        val author by belongsTo<Author>("author_id").uniqueIndex().inverse(Author::biography)
    }

    private class Topic : EntSchema("topics", clientName = "topics") {
        override val id = EntId.long()
    }

    private class AuthorTopic : EntSchema("author_topics", clientName = "authorTopics") {
        override val id = EntId.long()
        val author by belongsTo<Author>("author_id")
        val topic by belongsTo<Topic>("topic_id")
    }

    /** A schema whose many-to-many edge names neither `throughLink` nor `throughEntity`. */
    private class Untagged : EntSchema("untagged", clientName = "untagged") {
        override val id = EntId.long()
        val topics by manyToMany<Topic>()
    }

    /** A schema whose `books` property declares a new edge each time it is read. */
    private class Shelf : EntSchema("shelves", clientName = "shelves") {
        override val id = EntId.long()
        val books get() = hasMany<Book>()
    }

    private class Book : EntSchema("books", clientName = "books") {
        override val id = EntId.long()
        val shelf by belongsTo<Shelf>("shelf_id").inverse(Shelf::books)
    }

    /** A schema whose own edge names a property that declares a new edge each time it is read. */
    private class Folder : EntSchema("folders", clientName = "folders") {
        override val id = EntId.long()
        val subfolders get() = hasMany<Folder>()
        val parent by belongsTo<Folder>("parent_id").inverse(Folder::subfolders)
    }

    private class Reader : EntSchema("readers", clientName = "readers") {
        override val id = EntId.long()
        val topics by manyToMany<Topic>().throughEntity<Subscription>(Subscription::reader, Subscription::topic)
    }

    /** A junction whose two properties each declare a new edge each time they are read. */
    private class Subscription : EntSchema("subscriptions", clientName = "subscriptions") {
        override val id = EntId.long()
        val reader get() = belongsTo<Reader>("reader_id")
        val topic get() = belongsTo<Topic>("topic_id")
    }

    /** A team whose `borrowedMembers` property returns the `members` edge of another team. */
    private class Team(private val otherTeam: Team?) : EntSchema("teams", clientName = "teams") {
        override val id = EntId.long()
        val members by hasMany<Member>()
        internal val borrowedMembers: HasManyHandle<Member> get() = otherTeam!!.members
    }

    private class Member : EntSchema("members", clientName = "members") {
        override val id = EntId.long()
        val team by belongsTo<Team>("team_id").inverse(Team::borrowedMembers)
    }

    private class Club : EntSchema("clubs", clientName = "clubs") {
        override val id = EntId.long()
        val players by manyToMany<Player>().throughEntity<Signing>(Signing::borrowedClub, Signing::borrowedPlayer)
    }

    private class Player : EntSchema("players", clientName = "players") {
        override val id = EntId.long()
    }

    /** A junction whose two `borrowed` properties return the edges of another signing. */
    private class Signing(private val otherSigning: Signing?) : EntSchema("signings", clientName = "signings") {
        override val id = EntId.long()
        val club by belongsTo<Club>("club_id")
        val player by belongsTo<Player>("player_id")
        internal val borrowedClub: BelongsToHandle<Club> get() = otherSigning!!.club
        internal val borrowedPlayer: BelongsToHandle<Player> get() = otherSigning!!.player
    }

    @Test
    fun `edges whose targets and junctions are among the schemas have no problems`() {
        val problems = EntSchema.findEdgeResolutionProblems(
            listOf(Author(), Article(), Biography(), Topic(), AuthorTopic()),
        )

        assertEquals(emptyList(), problems)
    }

    @Test
    fun `a belongsTo target that is not among the schemas is reported`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Article()))

        assertEquals(listOf("Schema 'Article': edge 'author': target schema Author is not among the schemas"), problems)
    }

    @Test
    fun `a hasMany target that is not among the schemas is reported`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Author(), Biography(), Topic(), AuthorTopic()))

        assertEquals(
            listOf("Schema 'Author': edge 'articles': target schema Article is not among the schemas"),
            problems,
        )
    }

    @Test
    fun `a hasOne target that is not among the schemas is reported`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Author(), Article(), Topic(), AuthorTopic()))

        assertEquals(
            listOf("Schema 'Author': edge 'biography': target schema Biography is not among the schemas"),
            problems,
        )
    }

    @Test
    fun `a manyToMany target that is not among the schemas is reported`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Author(), Article(), Biography(), AuthorTopic()))

        assertEquals(
            listOf(
                "Schema 'Author': edge 'topics': target schema Topic is not among the schemas",
                "Schema 'AuthorTopic': edge 'topic': target schema Topic is not among the schemas",
            ),
            problems,
        )
    }

    @Test
    fun `a manyToMany junction that is not among the schemas is reported`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Author(), Article(), Biography(), Topic()))

        assertEquals(
            listOf("Schema 'Author': edge 'topics': junction schema AuthorTopic is not among the schemas"),
            problems,
        )
    }

    @Test
    fun `a manyToMany without a write model is reported`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Untagged(), Topic()))

        assertEquals(
            listOf(
                "Schema 'Untagged': manyToMany edge 'topics' must declare a write model — call either " +
                    "throughLink<Junction>(sourceEdge, targetEdge) (pure relationship storage) or " +
                    "throughEntity<Junction>(sourceEdge, targetEdge) (junction is a domain entity)",
            ),
            problems,
        )
    }

    @Test
    fun `an inverse property that declares an edge when read is reported`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Shelf(), Book()))

        assertEquals(
            listOf(
                "Schema 'Book': edge 'shelf': inverse() reference 'books' on Shelf is a computed getter that " +
                    "created new declarations — use a field-backed val instead",
            ),
            problems,
        )
    }

    @Test
    fun `an inverse property on the edge's own schema that declares an edge when read is reported`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Folder()))

        assertEquals(
            listOf(
                "Schema 'Folder': edge 'parent': inverse() reference 'subfolders' on Folder is a computed getter " +
                    "that created new declarations — use a field-backed val instead",
            ),
            problems,
        )
    }

    @Test
    fun `junction properties that declare an edge when read are reported`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Reader(), Topic(), Subscription()))

        assertEquals(
            listOf(
                "Schema 'Reader': edge 'topics': sourceEdge reference 'reader' on Subscription is a computed " +
                    "getter that created new declarations — use a field-backed val instead",
                "Schema 'Reader': edge 'topics': targetEdge reference 'topic' on Subscription is a computed " +
                    "getter that created new declarations — use a field-backed val instead",
            ),
            problems,
        )
    }

    @Test
    fun `an inverse property that returns an edge of another schema is reported`() {
        val team = Team(otherTeam = Team(otherTeam = null))

        val problems = EntSchema.findEdgeResolutionProblems(listOf(team, Member()))

        assertEquals(
            listOf(
                "Schema 'Member': edge 'team': inverse() reference 'borrowedMembers' on Team returns an edge that " +
                    "belongs to another schema — pass the property that declares the edge on Team",
            ),
            problems,
        )
    }

    @Test
    fun `junction properties that return an edge of another schema are reported`() {
        val signing = Signing(otherSigning = Signing(otherSigning = null))

        val problems = EntSchema.findEdgeResolutionProblems(listOf(Club(), Player(), signing))

        assertEquals(
            listOf(
                "Schema 'Club': edge 'players': sourceEdge reference 'borrowedClub' on Signing returns an edge " +
                    "that belongs to another schema — pass the property that declares the edge on Signing",
                "Schema 'Club': edge 'players': targetEdge reference 'borrowedPlayer' on Signing returns an edge " +
                    "that belongs to another schema — pass the property that declares the edge on Signing",
            ),
            problems,
        )
    }

    @Test
    fun `every edge that cannot be resolved is listed`() {
        val problems = EntSchema.findEdgeResolutionProblems(listOf(Article(), Biography(), AuthorTopic()))

        assertEquals(
            listOf(
                "Schema 'Article': edge 'author': target schema Author is not among the schemas",
                "Schema 'Biography': edge 'author': target schema Author is not among the schemas",
                "Schema 'AuthorTopic': edge 'author': target schema Author is not among the schemas",
                "Schema 'AuthorTopic': edge 'topic': target schema Topic is not among the schemas",
            ),
            problems,
        )
    }
}
