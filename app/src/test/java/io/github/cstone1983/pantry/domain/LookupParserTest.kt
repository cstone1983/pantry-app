package io.github.cstone1983.pantry.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
