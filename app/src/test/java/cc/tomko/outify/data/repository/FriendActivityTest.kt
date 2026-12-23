package cc.tomko.outify.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FriendActivityTest {
    @Test
    fun newestFirstAndIncompleteEntriesDropped() {
        val body = """{"friends":[
            {"timestamp":1000,"user":{"uri":"spotify:user:a","name":"A"},
             "track":{"uri":"spotify:track:1","name":"One","imageUrl":"x","album":{"uri":"u","name":"n"},
                      "artist":{"uri":"u","name":"Artist"},"context":{"uri":"u","name":"n","index":0}}},
            {"timestamp":2000,"user":{"uri":"spotify:user:b","name":"B","imageUrl":null},
             "track":{"uri":"spotify:track:2","name":"Two","artist":null}},
            {"timestamp":3000,"user":{"uri":"spotify:user:c"}},
            {"timestamp":4000,"track":{"uri":"spotify:track:3"}}
        ],"other":true}"""
        val friends = parseFriendActivity(body)
        assertEquals(listOf("spotify:user:b", "spotify:user:a"), friends.map { it.userUri })
        assertEquals("", friends[0].artistName)
        assertEquals("Artist", friends[1].artistName)
    }

    @Test
    fun noFriendsFieldIsEmpty() {
        assertEquals(emptyList<FriendActivity>(), parseFriendActivity("{}"))
    }

    @Test
    fun unreadableBodyThrows() {
        assertThrows(Exception::class.java) { parseFriendActivity("<html>") }
    }
}
