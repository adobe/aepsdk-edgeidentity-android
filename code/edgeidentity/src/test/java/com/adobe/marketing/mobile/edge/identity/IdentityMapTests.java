/*
  Copyright 2021 Adobe. All rights reserved.
  This file is licensed to you under the Apache License, Version 2.0 (the "License");
  you may not use this file except in compliance with the License. You may obtain a copy
  of the License at http://www.apache.org/licenses/LICENSE-2.0
  Unless required by applicable law or agreed to in writing, software distributed under
  the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR REPRESENTATIONS
  OF ANY KIND, either express or implied. See the License for the specific language
  governing permissions and limitations under the License.
*/

package com.adobe.marketing.mobile.edge.identity;

import static com.adobe.marketing.mobile.util.NodeConfig.Scope.Subtree;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.adobe.marketing.mobile.util.CollectionEqualCount;
import com.adobe.marketing.mobile.util.JSONAsserts;
import com.adobe.marketing.mobile.util.JSONUtils;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;
import org.junit.Test;

public class IdentityMapTests {

	@Test
	public void test_AddItem() {
		// test
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("California"), "location");

		// verify
		String expected =
			"{\n" +
			"  \"identityMap\": {\n" +
			"    \"location\": [\n" +
			"      {\n" +
			"        \"id\": \"California\"\n" +
			"      }\n" +
			"    ]\n" +
			"  }\n" +
			"}";

		JSONAsserts.assertExactMatch(
			expected,
			map.asXDMMap(false),
			new CollectionEqualCount(Subtree),
			new CollectionEqualCount(false, Subtree, "identityMap.location[0]")
		);
	}

	@Test
	public void test_addItem_withEmptyID_notAdded() {
		// test
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem(""), "location");
		assertTrue(map.isEmpty());
	}

	@Test
	public void test_AddItem_InvalidInputs() {
		// test
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("California"), "");
		map.addItem(new IdentityItem("California"), null);
		map.addItem(null, "namespace");

		// verify
		assertTrue(map.isEmpty());
	}

	@Test
	public void test_getIdentityItemsForNamespace() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "Location", 3 items with namespace "Login"

		// test
		List<IdentityItem> locationItems = sampleUserMap.getIdentityItemsForNamespace("location");

		// verify
		assertEquals(2, locationItems.size());
		assertEquals("280 Highway Lane", locationItems.get(0).getId());
		assertEquals("California", locationItems.get(1).getId());

		// verify the login namespace returns 3 items
		assertEquals(3, sampleUserMap.getIdentityItemsForNamespace("login").size());
	}

	@Test
	public void test_getIdentityItemsForNamespace_InvalidInputs() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "Location", 3 items with namespace "Login"

		// test 1
		List<IdentityItem> items = sampleUserMap.getIdentityItemsForNamespace("");
		assertEquals(0, items.size());

		// test 2
		items = sampleUserMap.getIdentityItemsForNamespace(null);
		assertEquals(0, items.size());

		// test 3
		items = sampleUserMap.getIdentityItemsForNamespace("unavailable");
		assertEquals(0, items.size());
	}

	@Test
	public void test_RemoveItem() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "Location", 3 items with namespace "Login"

		// test
		sampleUserMap.removeItem(new IdentityItem("California"), "location");

		// verify
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertEquals(1, castedMap.get("location").size());
		assertEquals(3, castedMap.get("login").size());

		// test 2
		sampleUserMap.removeItem(new IdentityItem("280 Highway Lane"), "location");
		sampleUserMap.removeItem(new IdentityItem("Student"), "login");

		// verify
		Map<String, List<IdentityItem>> castedMap2 = getCastedIdentityMap(sampleUserMap);
		assertNull(castedMap2.get("location"));
		assertEquals(2, castedMap2.get("login").size());
	}

	@Test
	public void test_RemoveItem_InvalidInputs() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "Location", 3 items with namespace "Login"

		// test
		sampleUserMap.removeItem(new IdentityItem("California"), "");
		sampleUserMap.removeItem(new IdentityItem("California"), null);
		sampleUserMap.removeItem(null, "location");

		// verify the existing identityMap is unchanged
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertEquals(2, castedMap.get("location").size());
		assertEquals(3, castedMap.get("login").size());
	}

	@Test
	public void test_merge() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "Location", 3 items with namespace "Login"

		// test
		IdentityMap newMap = new IdentityMap();
		newMap.addItem(new IdentityItem("doorNumber:544"), "location");
		sampleUserMap.merge(newMap);

		// verify the existing identityMap is unchanged
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertEquals(3, castedMap.get("location").size());
		assertEquals(3, castedMap.get("login").size());
	}

	@Test
	public void test_merge_sameItem_GetsReplaced() {
		// setup
		IdentityMap baseMap = new IdentityMap();
		baseMap.addItem(new IdentityItem("California", AuthenticatedState.LOGGED_OUT, false), "location");

		// test
		IdentityMap newMap = new IdentityMap();
		newMap.addItem(new IdentityItem("California", AuthenticatedState.AUTHENTICATED, true), "location");
		baseMap.merge(newMap);

		String expected =
			"{" +
			"  \"identityMap\": {" +
			"    \"location\": [" +
			"      {" +
			"        \"id\": \"California\"," +
			"        \"authenticatedState\": \"authenticated\"," +
			"        \"primary\": true" +
			"      }" +
			"    ]" +
			"  }" +
			"}";

		JSONAsserts.assertEquals(expected, baseMap.asXDMMap(false));
	}

	@Test
	public void test_merge_EmptyIdentityMap() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "Location", 3 items with namespace "Login"

		// test
		sampleUserMap.merge(new IdentityMap());

		// verify the existing identityMap is unchanged
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertEquals(2, castedMap.get("location").size());
		assertEquals(3, castedMap.get("login").size());
	}

	@Test
	public void test_merge_nullMap() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "location", 3 items with namespace "login"

		// test
		sampleUserMap.merge(null);

		// verify the existing identityMap is unchanged
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertEquals(2, castedMap.get("location").size());
		assertEquals(3, castedMap.get("login").size());
	}

	@Test
	public void test_removeAllIdentityItemsForNamespace() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "location", 3 items with namespace "login"

		// test
		sampleUserMap.clearItemsForNamespace("location");

		// verify
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertNull(castedMap.get("location"));
		assertEquals(3, castedMap.get("login").size());
	}

	@Test
	public void test_removeAllIdentityItemsForNamespace_InvalidNamespace() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "location", 3 items with namespace "login"

		// test
		sampleUserMap.clearItemsForNamespace(null);
		sampleUserMap.clearItemsForNamespace("");

		// verify the existing identityMap is unchanged
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertEquals(2, castedMap.get("location").size());
		assertEquals(3, castedMap.get("login").size());
	}

	@Test
	public void test_removeAllIdentityItemsForNamespace_onEmptyMap() {
		// setup
		IdentityMap emptyMap = new IdentityMap();

		// test
		emptyMap.clearItemsForNamespace("location");
		assertTrue(emptyMap.asXDMMap(false).isEmpty());
	}

	@Test
	public void test_remove() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "location", 3 items with namespace "login"
		IdentityMap tobeRemovedMap = new IdentityMap();
		tobeRemovedMap.addItem(new IdentityItem("Student"), "login");
		tobeRemovedMap.addItem(new IdentityItem("California"), "location");

		// test
		sampleUserMap.remove(tobeRemovedMap);

		// verify
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertEquals(1, castedMap.get("location").size());
		assertEquals(2, castedMap.get("login").size());
	}

	@Test
	public void test_remove_NullAndEmptyMap() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "location", 3 items with namespace "login"

		// test
		sampleUserMap.remove(null);
		sampleUserMap.remove(new IdentityMap());

		// verify the existing identityMap is unchanged
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertEquals(2, castedMap.get("location").size());
		assertEquals(3, castedMap.get("login").size());
	}

	@Test
	public void test_remove_nonexistentNamespaceAndItems() {
		// setup
		IdentityMap sampleUserMap = buildSampleIdentityMap(); // 2 items with namespace "location", 3 items with namespace "login"
		IdentityMap tobeRemovedMap = new IdentityMap();
		tobeRemovedMap.addItem(new IdentityItem("California"), "nonexistentNamespace");
		tobeRemovedMap.addItem(new IdentityItem("nonexistentID"), "login");

		// test
		sampleUserMap.remove(tobeRemovedMap);

		// verify the existing identityMap is unchanged
		Map<String, List<IdentityItem>> castedMap = getCastedIdentityMap(sampleUserMap);
		assertEquals(2, castedMap.get("location").size());
		assertEquals(3, castedMap.get("login").size());
	}

	@Test
	public void test_FromData() throws Exception {
		// setup
		final String jsonStr =
			"{\n" +
			"      \"identityMap\": {\n" +
			"        \"ECID\": [\n" +
			"          {\n" +
			"            \"id\":randomECID,\n" +
			"            \"authenticatedState\": \"ambiguous\",\n" +
			"            \"primary\": true\n" +
			"          }\n" +
			"        ],\n" +
			"        \"USERID\": [\n" +
			"          {\n" +
			"            \"id\":someUserID,\n" +
			"            \"authenticatedState\": \"authenticated\",\n" +
			"            \"primary\": false\n" +
			"          }\n" +
			"        ]\n" +
			"      }\n" +
			"}";

		final JSONObject jsonObject = new JSONObject(jsonStr);
		final Map<String, Object> xdmData = JSONUtils.toMap(jsonObject);

		// test
		IdentityMap map = IdentityMap.fromXDMMap(xdmData);

		// verify
		JSONAsserts.assertEquals(jsonStr, map.asXDMMap(false));
	}

	@Test
	public void test_FromData_removesItem_emptyId() throws Exception {
		// setup
		final String jsonStr =
			"{\n" +
			"      \"identityMap\": {\n" +
			"        \"ECID\": [\n" +
			"          {\n" +
			"            \"id\":randomECID,\n" +
			"            \"authenticatedState\": \"ambiguous\",\n" +
			"            \"primary\": true\n" +
			"          }\n" +
			"        ],\n" +
			"        \"USERID\": [\n" +
			"          {\n" +
			"            \"id\":\"\",\n" +
			"            \"authenticatedState\": \"authenticated\",\n" +
			"            \"primary\": false\n" +
			"          }\n" +
			"        ]\n" +
			"      }\n" +
			"}";

		final JSONObject jsonObject = new JSONObject(jsonStr);
		final Map<String, Object> xdmData = JSONUtils.toMap(jsonObject);

		// test
		IdentityMap map = IdentityMap.fromXDMMap(xdmData);

		// verify
		final String expected =
			"{" +
			"      \"identityMap\": {" +
			"        \"ECID\": [" +
			"          {" +
			"            \"id\": \"randomECID\"," +
			"            \"authenticatedState\": \"ambiguous\"," +
			"            \"primary\": true" +
			"          }" +
			"        ]" +
			"      }" +
			"}";

		JSONAsserts.assertEquals(expected, map.asXDMMap(false));
	}

	@Test
	public void test_FromData_removesItem_missingId() throws Exception {
		// setup
		final String jsonStr =
			"{" +
			"      \"identityMap\": {" +
			"        \"ECID\": [" +
			"          {" +
			"            \"id\":randomECID," +
			"            \"authenticatedState\": \"ambiguous\"," +
			"            \"primary\": true" +
			"          }" +
			"        ]," +
			"        \"USERID\": [" +
			"          {" +
			"            \"authenticatedState\": \"authenticated\"," +
			"            \"primary\": false" +
			"          }" +
			"        ]" +
			"      }" +
			"}";

		final JSONObject jsonObject = new JSONObject(jsonStr);
		final Map<String, Object> xdmData = JSONUtils.toMap(jsonObject);

		// test
		IdentityMap map = IdentityMap.fromXDMMap(xdmData);

		// verify
		final String expected =
			"{" +
			"      \"identityMap\": {" +
			"        \"ECID\": [" +
			"          {" +
			"            \"id\": \"randomECID\"," +
			"            \"authenticatedState\": \"ambiguous\"," +
			"            \"primary\": true" +
			"          }" +
			"        ]" +
			"      }" +
			"}";
		JSONAsserts.assertEquals(expected, map.asXDMMap(false));
	}

	@Test
	public void testFromXDMMap_NullAndEmptyData() {
		assertNull(IdentityMap.fromXDMMap(null));
		assertNull(IdentityMap.fromXDMMap(new HashMap<String, Object>()));
	}

	@Test
	public void testFromXDMMap_InvalidNamespace() throws Exception {
		// setup
		// ECID namespace is map instead of list
		final String invalidJsonStr =
			"{" +
			"  \"identityMap\": {" +
			"    \"ECID\": {" +
			"        \"id\": \"randomECID\"," +
			"        \"authenticatedState\": \"ambiguous\"," +
			"        \"primary\": true" +
			"    }" +
			"  }" +
			"}";

		final JSONObject jsonObject = new JSONObject(invalidJsonStr);
		final Map<String, Object> xdmData = JSONUtils.toMap(jsonObject);

		// test
		IdentityMap map = IdentityMap.fromXDMMap(xdmData);

		// verify
		assertTrue(map.isEmpty());
	}

	@Test
	public void testFromXDMMap_InvalidItemForNamespace() throws Exception {
		// setup
		// namespace is an array of arrays instead of an array of identity items
		final String invalidJsonStr =
			"{" +
			"  \"identityMap\": {" +
			"    \"ECID\": [{" +
			"        \"id\": \"randomECID\"," +
			"        \"authenticatedState\": \"ambiguous\"," +
			"        \"primary\": true" +
			"    }]," +
			"    \"namespace\": [" +
			"       [ \"arrayInsteadOfMap\", \"invalid\"]" +
			"    ]" +
			"  }," +
			"}";

		final JSONObject jsonObject = new JSONObject(invalidJsonStr);
		final Map<String, Object> xdmData = JSONUtils.toMap(jsonObject);

		// test
		IdentityMap map = IdentityMap.fromXDMMap(xdmData);

		// verify
		// only ECID namespace is correct, namespace should be dropped due to invalid format
		assertEquals(1, map.getNamespaces().size());
		assertEquals("ECID", map.getNamespaces().get(0));
	}

	@Test
	public void testFromXDMMap_InvalidIdentityMap() throws Exception {
		// setup
		final String invalidJsonStr = "{\"identityMap\": [\"not a map\"]}";

		final JSONObject jsonObject = new JSONObject(invalidJsonStr);
		final Map<String, Object> xdmData = JSONUtils.toMap(jsonObject);

		// test
		IdentityMap map = IdentityMap.fromXDMMap(xdmData);

		// verify
		assertNull(map);
	}

	@Test
	public void testAsXDMMap_AllowEmptyFalse() {
		IdentityMap map = new IdentityMap();
		Map xdmMap = map.asXDMMap(false);
		assertTrue(xdmMap.isEmpty());
	}

	@Test
	public void testAsXDMMap_AllowEmptyTrue() {
		IdentityMap map = new IdentityMap();
		Map xdmMap = map.asXDMMap(true);

		// verify that the base xdm key identityMap is present
		assertEquals(1, xdmMap.size());
		assertEquals(new HashMap<>(), xdmMap.get(IdentityConstants.XDMKeys.IDENTITY_MAP));
	}

	// ========================================================================================
	// primary identity guard
	// ========================================================================================

	@Test
	public void testAddItem_secondIdentityInPrimaryNamespace_throwsAndKeepsExisting() {
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, true), "Email");

		IllegalArgumentException error = assertThrows(
			IllegalArgumentException.class,
			() -> map.addItem(new IdentityItem("b@example.com", AuthenticatedState.AMBIGUOUS, false), "Email")
		);

		assertEquals(IdentityMap.MULTIPLE_PRIMARY_IDENTITIES_ERROR, error.getMessage());
		List<IdentityItem> items = map.getIdentityItemsForNamespace("Email");
		assertEquals(1, items.size());
		assertEquals("a@example.com", items.get(0).getId());
	}

	@Test
	public void testAddItem_primaryIdentityIntoNamespaceWithAnotherIdentity_throws() {
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, false), "Email");

		assertThrows(
			IllegalArgumentException.class,
			() -> map.addItem(new IdentityItem("b@example.com", AuthenticatedState.AMBIGUOUS, true), "Email")
		);

		assertEquals(1, map.getIdentityItemsForNamespace("Email").size());
	}

	@Test
	public void testAddItem_twoPrimaryIdentitiesInSameNamespace_throws() {
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, true), "Email");

		assertThrows(
			IllegalArgumentException.class,
			() -> map.addItem(new IdentityItem("b@example.com", AuthenticatedState.AMBIGUOUS, true), "Email")
		);
	}

	@Test
	public void testAddItem_sameIdInPrimaryNamespace_replacesWithoutError() {
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, true), "Email");
		map.addItem(new IdentityItem("A@example.com", AuthenticatedState.AUTHENTICATED, true), "Email");

		List<IdentityItem> items = map.getIdentityItemsForNamespace("Email");
		assertEquals(1, items.size());
		assertEquals(AuthenticatedState.AUTHENTICATED, items.get(0).getAuthenticatedState());
	}

	@Test
	public void testAddItem_primaryIdentitiesInDifferentNamespaces_allowed() {
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, true), "Email");
		map.addItem(new IdentityItem("1234", AuthenticatedState.AMBIGUOUS, true), "ECID");

		assertEquals(1, map.getIdentityItemsForNamespace("Email").size());
		assertEquals(1, map.getIdentityItemsForNamespace("ECID").size());
	}

	@Test
	public void testAddItem_manyIdentitiesInNamespaceWithoutPrimary_allowed() {
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, true), "Email");
		map.addItem(new IdentityItem("1111", AuthenticatedState.AMBIGUOUS, false), "ECID");
		map.addItem(new IdentityItem("2222", AuthenticatedState.AMBIGUOUS, false), "ECID");

		assertEquals(2, map.getIdentityItemsForNamespace("ECID").size());
	}

	@Test
	public void testAddItem_reservedNamespaceWithPrimary_allowsSecondIdentity() {
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("1111", AuthenticatedState.AMBIGUOUS, true), "ECID");
		map.addItem(new IdentityItem("2222", AuthenticatedState.AMBIGUOUS, false), "ECID");
		map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, false), "Email");

		assertEquals(2, map.getIdentityItemsForNamespace("ECID").size());
		assertEquals(1, map.getIdentityItemsForNamespace("Email").size());
	}

	@Test
	public void testAddItem_reservedNamespacesAreNotCheckedCaseInsensitive() {
		for (String namespace : new String[] { "ECID", "ecid", "GAID", "IDFA", "idfa" }) {
			IdentityMap map = new IdentityMap();
			map.addItem(new IdentityItem("1111", AuthenticatedState.AMBIGUOUS, true), namespace);
			map.addItem(new IdentityItem("2222", AuthenticatedState.AMBIGUOUS, true), namespace);

			assertEquals(namespace, 2, map.getIdentityItemsForNamespace(namespace).size());
		}
	}

	@Test
	public void testAddItem_updatingExistingPrimaryInMapWithStoredDuplicates_isAllowed() {
		// stored before the check existed: a primary email next to another email
		IdentityMap map = buildMapWithoutCheck(true, false);

		map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AUTHENTICATED, true), "Email");

		List<IdentityItem> items = map.getIdentityItemsForNamespace("Email");
		assertEquals(2, items.size());
		assertEquals(AuthenticatedState.AUTHENTICATED, items.get(0).getAuthenticatedState());
	}

	@Test
	public void testMerge_updatingExistingPrimaryInMapWithStoredDuplicates_isNotSkipped() {
		IdentityMap map = buildMapWithoutCheck(true, false);

		IdentityMap update = new IdentityMap();
		update.addItem(new IdentityItem("a@example.com", AuthenticatedState.AUTHENTICATED, true), "Email");
		map.merge(update);

		assertEquals(
			AuthenticatedState.AUTHENTICATED,
			map.getIdentityItemsForNamespace("Email").get(0).getAuthenticatedState()
		);
	}

	@Test
	public void testAddItem_replacementThatMakesNamespacePrimaryWithOtherIdentities_throws() {
		// no primary yet, two identities
		IdentityMap map = buildMapWithoutCheck(false, false);

		assertThrows(
			IllegalArgumentException.class,
			() -> map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, true), "Email")
		);
	}

	private IdentityMap buildMapWithoutCheck(final boolean firstPrimary, final boolean secondPrimary) {
		Map<String, Object> xdm = new HashMap<>();
		Map<String, Object> identityMap = new HashMap<>();
		List<Map<String, Object>> emails = new java.util.ArrayList<>();
		emails.add(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, firstPrimary).toObjectMap());
		emails.add(new IdentityItem("b@example.com", AuthenticatedState.AMBIGUOUS, secondPrimary).toObjectMap());
		identityMap.put("Email", emails);
		xdm.put(IdentityConstants.XDMKeys.IDENTITY_MAP, identityMap);
		return IdentityMap.fromXDMMap(xdm);
	}

	@Test
	public void testMerge_conflictingIdentityIsSkippedWithoutError() {
		IdentityMap map = new IdentityMap();
		map.addItem(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, true), "Email");

		IdentityMap update = new IdentityMap();
		update.addItem(new IdentityItem("b@example.com", AuthenticatedState.AMBIGUOUS, false), "Email");
		update.addItem(new IdentityItem("1234", AuthenticatedState.AMBIGUOUS, false), "ECID");

		map.merge(update);

		List<IdentityItem> emails = map.getIdentityItemsForNamespace("Email");
		assertEquals(1, emails.size());
		assertEquals("a@example.com", emails.get(0).getId());
		assertEquals(1, map.getIdentityItemsForNamespace("ECID").size());
	}

	@Test
	public void testMerge_duplicatesInsideTheMergedMapKeepOnlyTheFirst() {
		Map<String, Object> xdm = new HashMap<>();
		Map<String, Object> identityMap = new HashMap<>();
		List<Map<String, Object>> emails = new java.util.ArrayList<>();
		emails.add(new IdentityItem("a@example.com", AuthenticatedState.AMBIGUOUS, true).toObjectMap());
		emails.add(new IdentityItem("b@example.com", AuthenticatedState.AMBIGUOUS, true).toObjectMap());
		identityMap.put("Email", emails);
		xdm.put(IdentityConstants.XDMKeys.IDENTITY_MAP, identityMap);
		IdentityMap update = IdentityMap.fromXDMMap(xdm);

		IdentityMap map = new IdentityMap();
		map.merge(update);

		List<IdentityItem> items = map.getIdentityItemsForNamespace("Email");
		assertEquals(1, items.size());
		assertEquals("a@example.com", items.get(0).getId());
	}

	private Map<String, List<IdentityItem>> getCastedIdentityMap(final IdentityMap map) {
		final Map<String, Object> xdmMap = map.asXDMMap(false);
		return (Map<String, List<IdentityItem>>) xdmMap.get(IdentityConstants.XDMKeys.IDENTITY_MAP);
	}

	private IdentityMap buildSampleIdentityMap() {
		// User Login Identity Items
		IdentityItem email = new IdentityItem("john@doe", AuthenticatedState.AUTHENTICATED, false);
		IdentityItem userName = new IdentityItem("John Doe", AuthenticatedState.AUTHENTICATED, false);
		IdentityItem accountType = new IdentityItem("Student", AuthenticatedState.AUTHENTICATED, false);

		// User Location Address Identity Items
		IdentityItem street = new IdentityItem("280 Highway Lane", AuthenticatedState.AMBIGUOUS, false);
		IdentityItem state = new IdentityItem("California", AuthenticatedState.AMBIGUOUS, false);

		IdentityMap adobeIdentityMap = new IdentityMap();
		adobeIdentityMap.addItem(email, "login");
		adobeIdentityMap.addItem(userName, "login");
		adobeIdentityMap.addItem(accountType, "login");

		adobeIdentityMap.addItem(street, "location");
		adobeIdentityMap.addItem(state, "location");
		return adobeIdentityMap;
	}
}
