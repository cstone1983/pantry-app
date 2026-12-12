package io.github.cstone1983.pantry.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookupParserTest {
  @Test fun openFoodFactsFound() {
    val body = """
      {"code":"0041196910759","status":1,"product":{
        "product_name":"Crushed Tomatoes","brands":"Cento, Cento Fine Foods","quantity":"28 oz",
        "categories_tags":["en:plant-based-foods-and-beverages","en:plant-based-foods","en:fruits-and-vegetables-based-foods","en:canned-foods","en:tomatoes-and-their-products","en:crushed-tomatoes"]}}
    """.trimIndent()
    val r = LookupParser.parseOpenFoodFacts(body)!!
    assertEquals("Crushed Tomatoes", r.name)
    assertEquals("Cento", r.brand)
    assertEquals("28 oz", r.size)
    assertEquals("canned", r.categoryId)
  }

  @Test fun openFoodFactsPastaAndMilk() {
    val pasta = """{"status":1,"product":{"product_name":"Penne","categories_tags":["en:plant-based-foods-and-beverages","en:cereals-and-potatoes","en:cereals-and-their-products","en:pastas","en:dry-pastas"]}}"""
    assertEquals("dry", LookupParser.parseOpenFoodFacts(pasta)!!.categoryId)
    val milk = """{"status":1,"product":{"product_name":"Whole Milk","categories_tags":["en:dairies","en:milks","en:whole-milks"]}}"""
    assertEquals("dairy", LookupParser.parseOpenFoodFacts(milk)!!.categoryId)
    val cola = """{"status":1,"product":{"product_name":"Cola","categories_tags":["en:beverages","en:carbonated-drinks","en:sodas","en:colas"]}}"""
    assertEquals("beverages", LookupParser.parseOpenFoodFacts(cola)!!.categoryId)
  }

  @Test fun openFoodFactsFallsBackToNameAndOtherNames() {
    val body = """{"status":1,"product":{"product_name":"","product_name_en":"Frozen Peas"}}"""
    val r = LookupParser.parseOpenFoodFacts(body)!!
    assertEquals("Frozen Peas", r.name)
    assertNull(r.brand)
    assertEquals("frozen", r.categoryId)
  }

  @Test fun openFoodFactsMissingOrBroken() {
    assertNull(LookupParser.parseOpenFoodFacts("""{"status":0,"status_verbose":"product not found"}"""))
    assertNull(LookupParser.parseOpenFoodFacts("""{"status":1,"product":{"brands":"X"}}"""))
    assertNull(LookupParser.parseOpenFoodFacts("<html>busy</html>"))
  }

  @Test fun upcItemDb() {
    val body = """{"code":"OK","total":1,"items":[{"title":"Jif Creamy Peanut Butter","brand":"Jif","size":"40 oz","category":"Food, Beverages & Tobacco > Food Items > Nut Butters"}]}"""
    val r = LookupParser.parseUpcItemDb(body)!!
    assertEquals("Jif Creamy Peanut Butter", r.name)
    assertEquals("Jif", r.brand)
    assertEquals("condiments", r.categoryId)
    assertNull(LookupParser.parseUpcItemDb("""{"code":"OK","total":0,"items":[]}"""))
    assertNull(LookupParser.parseUpcItemDb("""{"code":"TOO_FAST","message":"limit"}"""))
  }

  @Test fun guessesFromPlainText() {
    assertEquals("meat", LookupParser.guessCategory("Ground Beef 80/20"))
    assertEquals("household", LookupParser.guessCategory("Paper Towels 6 pack"))
    assertEquals("other", LookupParser.guessCategory("Mystery thing"))
  }

  @Test fun openFoodFactsFrontPhoto() {
    val body = """{"status":1,"product":{"product_name":"Cheerios",
      "image_front_url":"https://images.openfoodfacts.org/images/products/001/600/027/5287/front_en.98.400.jpg",
      "image_front_small_url":"https://images.openfoodfacts.org/images/products/001/600/027/5287/front_en.98.200.jpg"}}"""
    assertEquals(
      "https://images.openfoodfacts.org/images/products/001/600/027/5287/front_en.98.400.jpg",
      LookupParser.parseOpenFoodFacts(body)!!.imageUrl,
    )
  }

  @Test fun openFoodFactsPhotoFromSelectedImagesInAnyLanguage() {
    val body = """{"status":1,"product":{"product_name":"Lait",
      "selected_images":{"front":{"display":{"fr":"https://images.openfoodfacts.org/images/products/327/front_fr.5.400.jpg"}}}}}"""
    assertEquals(
      "https://images.openfoodfacts.org/images/products/327/front_fr.5.400.jpg",
      LookupParser.parseOpenFoodFacts(body)!!.imageUrl,
    )
    val english = """{"status":1,"product":{"product_name":"Milk",
      "selected_images":{"front":{"display":{"fr":"https://images.openfoodfacts.org/a_fr.jpg","en":"https://images.openfoodfacts.org/a_en.jpg"}}}}}"""
    assertEquals("https://images.openfoodfacts.org/a_en.jpg", LookupParser.parseOpenFoodFacts(english)!!.imageUrl)
  }

  @Test fun openFoodFactsPhotoOnlyFromItsOwnServersOverHttps() {
    val elsewhere = """{"status":1,"product":{"product_name":"X","image_front_url":"https://evil.example.com/x.jpg",
      "image_url":"http://images.openfoodfacts.org/plain-http.jpg"}}"""
    assertNull(LookupParser.parseOpenFoodFacts(elsewhere)!!.imageUrl)
    val none = """{"status":1,"product":{"product_name":"Y"}}"""
    assertNull(LookupParser.parseOpenFoodFacts(none)!!.imageUrl)
    // UPCitemdb answers never carry a photo.
    val upc = """{"code":"OK","items":[{"title":"Z","images":["https://images.openfoodfacts.org/z.jpg"]}]}"""
    assertNull(LookupParser.parseUpcItemDb(upc)!!.imageUrl)
  }

  @Test fun imageAddressesAllowed() {
    assertTrue(ImageUrls.isAllowed("https://images.openfoodfacts.org/images/products/1/front.jpg"))
    assertTrue(ImageUrls.isAllowed("https://static.openfoodfacts.org/x.png"))
    assertFalse(ImageUrls.isAllowed("http://images.openfoodfacts.org/x.jpg"))
    assertFalse(ImageUrls.isAllowed("https://openfoodfacts.org.evil.com/x.jpg"))
    assertFalse(ImageUrls.isAllowed("https://evilopenfoodfacts.org/x.jpg"))
    assertFalse(ImageUrls.isAllowed("https://user@images.openfoodfacts.org/x.jpg"))
    assertFalse(ImageUrls.isAllowed("https://images.openfoodfacts.org:8443/x.jpg"))
    assertFalse(ImageUrls.isAllowed("file:///sdcard/x.jpg"))
    assertFalse(ImageUrls.isAllowed(""))
    assertFalse(ImageUrls.isAllowed(null))
    assertFalse(ImageUrls.isAllowed("not a url at all"))
  }

  @Test fun pictureScaling() {
    assertEquals(1, ImageScaling.sampleSize(640, 480, 640))
    assertEquals(1, ImageScaling.sampleSize(1000, 800, 640))
    assertEquals(2, ImageScaling.sampleSize(1280, 960, 640))
    assertEquals(4, ImageScaling.sampleSize(4000, 3000, 640))
    assertEquals(8, ImageScaling.sampleSize(3000, 8000, 640))
    assertEquals(1, ImageScaling.sampleSize(0, 0, 640))
    assertEquals(640 to 480, ImageScaling.fit(1280, 960, 640))
    assertEquals(360 to 640, ImageScaling.fit(1080, 1920, 640))
    assertEquals(300 to 200, ImageScaling.fit(300, 200, 640))
  }

  @Test fun householdServerAnswer() {
    val o = JSONObject(
      """{"code":"0041196910759","found":true,"name":"Crushed Tomatoes","brand":"Cento","size":"28 oz",
        "categories":["en:canned-foods","en:crushed-tomatoes"],"image":"/images/0123456789abcdef0123456789abcdef",
        "source":"Kroger","credit":"Kroger","cached":false}""",
    )
    val r = LookupParser.parseServer(o)!!
    assertEquals("Crushed Tomatoes", r.name)
    assertEquals("Cento", r.brand)
    assertEquals("28 oz", r.size)
    assertEquals("canned", r.categoryId)
    assertEquals("Kroger", r.source)
    assertEquals("/images/0123456789abcdef0123456789abcdef", r.imageUrl)
  }

  @Test fun householdServerNotFoundOrOddPicture() {
    assertNull(LookupParser.parseServer(JSONObject("""{"code":"1","found":false}""")))
    assertNull(LookupParser.parseServer(JSONObject("""{"found":true,"name":""}""")))
    val r = LookupParser.parseServer(JSONObject("""{"found":true,"name":"Rice","brand":null,"image":"https://elsewhere.example/x.jpg"}"""))!!
    assertNull(r.brand)
    assertNull(r.imageUrl)
    assertEquals("Household server", r.source)
  }

  @Test fun claudeBarcodeAnswer() {
    val a = LookupParser.parseClaude(
      JSONObject("""{"code":"0041196910759","mode":"barcode","known":true,"name":"Black Beans","brand":"Greenfield","size":"15 oz",
        "category":"canned beans","confidence":0.92,"source":"Claude (barcode)","image":null,
        "found_at":"https://www.upcitemdb.com/upc/0041196910759"}"""),
    )!!
    assertTrue(a.known)
    assertEquals("https://www.upcitemdb.com/upc/0041196910759", a.foundAt)
    assertEquals("upcitemdb.com", a.foundOn)
    assertEquals("Black Beans", a.name)
    assertEquals("Greenfield", a.brand)
    assertEquals("15 oz", a.size)
    assertEquals("canned", a.categoryId)
    assertFalse(a.fromPhoto)
    assertNull(a.image)
  }

  @Test fun claudeFoundAtKeepsOnlyPlainHttpsPages() {
    fun found(url: String, known: Boolean = true, source: String = "Claude (barcode)") = LookupParser.parseClaude(
      JSONObject().put("known", known).put("name", "Soap").put("source", source).put("found_at", url),
    )!!.foundAt
    assertEquals("https://barcodes.example/upc/1", found("https://barcodes.example/upc/1"))
    assertNull(found("http://barcodes.example/upc/1"))
    assertNull(found("javascript:alert(1)"))
    assertNull(found("https://barcodes.example/upc/1?x=1"))
    assertNull(found("https://user@barcodes.example/"))
    assertNull(found("https://barcodes.example/upc/1", known = false))
    assertNull(found("https://barcodes.example/upc/1", source = "Claude (photo)"))
  }

  @Test fun claudePhotoAnswerKeepsOnlyTheServersOwnPicture() {
    val good = LookupParser.parseClaude(
      JSONObject("""{"known":true,"name":"Rolled Oats","brand":"","size":"42 oz","category":"breakfast cereal","confidence":0.7,
        "source":"Claude (photo)","image":"/images/0123456789abcdef0123456789abcdef"}"""),
    )!!
    assertTrue(good.fromPhoto)
    assertNull(good.brand)
    assertEquals("breakfast", good.categoryId)
    assertEquals("/images/0123456789abcdef0123456789abcdef", good.image)
    val odd = LookupParser.parseClaude(
      JSONObject("""{"known":true,"name":"Oats","source":"Claude (photo)","image":"https://example.com/x.jpg"}"""),
    )!!
    assertNull(odd.image)
  }

  @Test fun claudeUnknownOrNotClaude() {
    val unknown = LookupParser.parseClaude(
      JSONObject("""{"known":false,"name":"Maybe soup","brand":"Someone","confidence":0.3,"source":"Claude (barcode)"}"""),
    )!!
    assertFalse(unknown.known)
    assertEquals("", unknown.name)
    assertNull(unknown.brand)
    // "known" with no name is not an answer.
    assertFalse(LookupParser.parseClaude(JSONObject("""{"known":true,"name":"  ","source":"Claude (photo)"}"""))!!.known)
    assertNull(LookupParser.parseClaude(JSONObject("""{"known":true,"name":"Beans","source":"Open Food Facts"}""")))
  }

  @Test fun claudeNoBarcodeAnswerKeepsLooseCountAndUnit() {
    val a = LookupParser.parseClaude(
      JSONObject("""{"code":"","mode":"item","known":true,"name":"Bananas","brand":"","size":"","category":"fruit",
        "loose":true,"count":6,"unit":"Each","confidence":0.93,"source":"Claude (photo)","image":"/images/0123456789abcdef0123456789abcdef"}"""),
    )!!
    assertTrue(a.known)
    assertTrue(a.loose)
    assertEquals(6, a.count)
    assertEquals("each", a.unit)
    assertEquals("produce", a.categoryId)
    // Odd values are cleaned up, and nothing is kept when Claude doesn't know.
    val odd = LookupParser.parseClaude(
      JSONObject("""{"known":true,"name":"Onions","loose":true,"count":4000,"unit":"bag!","source":"Claude (photo)"}"""),
    )!!
    assertEquals(99, odd.count)
    assertEquals("bag", odd.unit)
    val unknown = LookupParser.parseClaude(
      JSONObject("""{"known":false,"name":"","loose":true,"count":3,"unit":"each","source":"Claude (photo)"}"""),
    )!!
    assertFalse(unknown.loose)
    assertEquals(0, unknown.count)
    assertNull(unknown.unit)
  }
}
