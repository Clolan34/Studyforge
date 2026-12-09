package com.readforge.app.documents

import java.io.ByteArrayInputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

private val safeEntities = setOf("amp", "lt", "gt", "apos", "quot")
private val numericEntity = Regex("#(?:[0-9]{1,7}|x[0-9A-Fa-f]{1,6})")

/** Only visits packaged XML. DTDs and custom entities are forbidden. */
internal fun visitSafeXml(
    data: ByteArray, maxEvents: Int, invalid: () -> Nothing, tooLarge: () -> Nothing,
    visit: (XmlPullParser, Int) -> Unit,
) {
    val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
    // On Android/KXml, document declaration processing defaults to false and
    // some implementations do not allow setting the unsupported feature even to false.
    if (parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        if (parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) invalid()
    }
    parser.setInput(ByteArrayInputStream(data), null)
    var events = 0
    while (true) {
        val type = parser.nextToken()
        if (type == XmlPullParser.END_DOCUMENT) break
        if (++events > maxEvents || parser.depth > 80) tooLarge()
        if (type == XmlPullParser.DOCDECL) invalid()
        if (type == XmlPullParser.ENTITY_REF && parser.name !in safeEntities &&
            parser.name?.matches(numericEntity) != true) invalid()
        visit(parser, type)
    }
}
