package it.calogerosanfilippo.aral.xml

import app.cash.turbine.test
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class XMLParserTests {

    @Test
    fun `a small flow buffer preserves every event in document order`() = runTest {
        val parser = XMLParserFactory.getParser()
        val items = (0 until 100).joinToString("") { "<item>$it</item>" }

        val events = parser.parse("<root>$items</root>").buffer(1).toList()

        assertEquals(304, events.size)
        assertEquals(XMLParserEvent.DocumentStart, events.first())
        assertElementStart(events[1], "root")
        repeat(100) { index ->
            val offset = 2 + index * 3
            assertElementStart(events[offset], "item")
            assertCharacterEvent(events[offset + 1], index.toString())
            assertElementEnd(events[offset + 2], "item")
        }
        assertElementEnd(events[302], "root")
        assertEquals(XMLParserEvent.DocumentEnd, events.last())
    }

    @Test
    fun `when the string to parse is empty the parser emits an error`() = runTest {

        val parser = XMLParserFactory.getParser()

        parser.parse("").test {

            assertEquals(XMLParserEvent.DocumentStart, awaitItem())
            assertErrorEvent(awaitItem())

            awaitComplete()
        }
    }

    @Test
    fun `when parsing a simple tag the parser emits start and end events`() = runTest {

        val parser = XMLParserFactory.getParser()

        parser.parse("<tag></tag>").test {
            assertEquals(XMLParserEvent.DocumentStart, awaitItem())

            assertElementStart(awaitItem(), "tag")

            assertElementEnd(awaitItem(), "tag")

            assertEquals(XMLParserEvent.DocumentEnd, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `when parsing a simple tag with attributes the parser emits the element start with all the attributes`() = runTest {

        val parser = XMLParserFactory.getParser()

        parser.parse("<tag attr1=\"val1\" attr2=\"val2\"></tag>").test {
            assertEquals(XMLParserEvent.DocumentStart, awaitItem())

            assertElementStart(awaitItem(), "tag", attributes = mapOf("attr1" to "val1", "attr2" to "val2"))

            assertElementEnd(awaitItem(), "tag")

            assertEquals(XMLParserEvent.DocumentEnd, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `when parsing a not valid XML the parser emits an error and completes`() = runTest {

        val parser = XMLParserFactory.getParser()

        parser.parse("<tag attr1=\"val1\" attr2=\"val2\"></tag").test {
            assertEquals(XMLParserEvent.DocumentStart, awaitItem())

            assertElementStart(awaitItem(), "tag", attributes = mapOf("attr1" to "val1", "attr2" to "val2"))

            assertIs<XMLParserEvent.Error>(awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `when parsing a tag with characters the parser emits the character event`() = runTest {

        val parser = XMLParserFactory.getParser()

        parser.parse("<tag>characters</tag>").test {
            assertEquals(XMLParserEvent.DocumentStart, awaitItem())

            assertElementStart(awaitItem(), "tag")

            assertCharacterEvent(awaitItem(), "characters")

            assertElementEnd(awaitItem(), "tag")

            assertEquals(XMLParserEvent.DocumentEnd, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `when parsing a tag with interleaved characters and elements the parser emits the correct events`() = runTest {

        val parser = XMLParserFactory.getParser()

        parser.parse("<root>Some text here<child>Child text</child>Some more text</root>").test {
            assertEquals(XMLParserEvent.DocumentStart, awaitItem())

            assertElementStart(awaitItem(), "root")

            assertCharacterEvent(awaitItem(), "Some text here")

            assertElementStart(awaitItem(), "child")

            assertCharacterEvent(awaitItem(), "Child text")

            assertElementEnd(awaitItem(), "child")

            assertCharacterEvent(awaitItem(), "Some more text")

            assertElementEnd(awaitItem(), "root")

            assertEquals(XMLParserEvent.DocumentEnd, awaitItem())

            awaitComplete()
        }
    }

    @Test
    fun `when parsing a tag with a default namespace the parser emits the namespace URI`() = runTest {
        val parser = XMLParserFactory.getParser()

        parser.parse("""<feed xmlns="http://www.w3.org/2005/Atom"><title>Hello</title></feed>""").test {
            assertEquals(XMLParserEvent.DocumentStart, awaitItem())

            assertElementStart(awaitItem(), "feed", namespaceURI = "http://www.w3.org/2005/Atom", localName = "feed")
            assertElementStart(awaitItem(), "title", namespaceURI = "http://www.w3.org/2005/Atom", localName = "title")
            assertCharacterEvent(awaitItem(), "Hello")
            assertElementEnd(awaitItem(), "title", namespaceURI = "http://www.w3.org/2005/Atom", localName = "title")
            assertElementEnd(awaitItem(), "feed", namespaceURI = "http://www.w3.org/2005/Atom", localName = "feed")

            assertEquals(XMLParserEvent.DocumentEnd, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `when parsing a tag with a prefixed namespace the qualified name includes the prefix`() = runTest {
        val parser = XMLParserFactory.getParser()

        parser.parse("""<feed xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Hello</dc:title></feed>""").test {
            assertEquals(XMLParserEvent.DocumentStart, awaitItem())

            assertElementStart(awaitItem(), "feed", namespaceURI = null, localName = "feed")
            assertElementStart(awaitItem(), "dc:title", namespaceURI = "http://purl.org/dc/elements/1.1/", localName = "title")
            assertCharacterEvent(awaitItem(), "Hello")
            assertElementEnd(awaitItem(), "dc:title", namespaceURI = "http://purl.org/dc/elements/1.1/", localName = "title")
            assertElementEnd(awaitItem(), "feed", namespaceURI = null, localName = "feed")

            assertEquals(XMLParserEvent.DocumentEnd, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `when parsing a tag with a CDATA section the parser emits a CharactersFound event`() = runTest {
        val parser = XMLParserFactory.getParser()

        parser.parse("""
            <note>This is text outside CDATA<message><![CDATA[This <b>will not</b> be parsed as XML]]></message></note>
            """).test {
            assertEquals(XMLParserEvent.DocumentStart, awaitItem())

            assertElementStart(awaitItem(), "note")
            assertCharacterEvent(awaitItem(), "This is text outside CDATA")

            assertElementStart(awaitItem(), "message")
            assertCharacterEvent(awaitItem(), "This <b>will not</b> be parsed as XML")

            assertElementEnd(awaitItem(), "message")
            assertElementEnd(awaitItem(), "note")

            assertEquals(XMLParserEvent.DocumentEnd, awaitItem())

            awaitComplete()
        }
    }
}

private fun assertElementStart(
    event: XMLParserEvent,
    name: String,
    namespaceURI: String? = null,
    localName: String = name,
    attributes: Map<String, String> = emptyMap(),
) {
    assertIs<XMLParserEvent.ElementStartFound>(event)
    assertEquals(name, event.name)
    assertEquals(namespaceURI, event.namespaceURI)
    assertEquals(localName, event.localName)
    assertEquals(attributes, event.attributes)
}

private fun assertElementEnd(
    event: XMLParserEvent,
    name: String,
    namespaceURI: String? = null,
    localName: String = name,
) {
    assertIs<XMLParserEvent.ElementEndFound>(event)
    assertEquals(name, event.name)
    assertEquals(namespaceURI, event.namespaceURI)
    assertEquals(localName, event.localName)
}


private fun assertCharacterEvent(event: XMLParserEvent, characters: String) {
    assertIs<XMLParserEvent.CharactersFound>(event)
    assertEquals(characters, event.characters)
}

private fun assertErrorEvent(event: XMLParserEvent) {
    assertIs<XMLParserEvent.Error>(event)
}