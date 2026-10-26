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

import static com.adobe.marketing.mobile.edge.identity.IdentityTestUtil.TestItem;
import static com.adobe.marketing.mobile.edge.identity.IdentityTestUtil.buildRemoveIdentityRequest;
import static com.adobe.marketing.mobile.edge.identity.IdentityTestUtil.buildUpdateIdentityRequest;
import static com.adobe.marketing.mobile.edge.identity.IdentityTestUtil.createXDMIdentityMap;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import android.app.Application;
import com.adobe.marketing.mobile.Event;
import com.adobe.marketing.mobile.EventSource;
import com.adobe.marketing.mobile.EventType;
import com.adobe.marketing.mobile.ExtensionApi;
import com.adobe.marketing.mobile.ExtensionEventListener;
import com.adobe.marketing.mobile.MobileCore;
import com.adobe.marketing.mobile.SharedStateResolution;
import com.adobe.marketing.mobile.SharedStateResolver;
import com.adobe.marketing.mobile.SharedStateResult;
import com.adobe.marketing.mobile.SharedStateStatus;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.MockitoAnnotations;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;

public class IdentityExtensionTests {

	private IdentityExtension extension;
	private MockedStatic<MobileCore> mobileCore;

	@Mock
	ExtensionApi mockExtensionApi;

	@Mock
	SharedStateResolver mockSharedStateResolver;

	@Mock
	IdentityState mockIdentityState;

	@Before
	public void setup() {
		MockitoAnnotations.openMocks(this);
		final Application application = Mockito.mock(Application.class);
		when(application.getPackageName()).thenReturn("com.example");
		mobileCore = Mockito.mockStatic(MobileCore.class);
		mobileCore.when(MobileCore::getApplication).thenReturn(application);
	}

	@After
	public void teardown() {
		mobileCore.close();
	}

	@Test
	public void ruleResponseListener_sendsForwardedOperationalDataToEdge() {
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		final List<Event> dispatched = new ArrayList<>();
		doAnswer(call -> {
				dispatched.add(call.getArgument(0));
				return null;
			})
			.when(mockExtensionApi)
			.dispatch(any());
		extension.onRegistered();
		final Event original = new Event.Builder(
			IdentityConstants.EventNames.UPDATE_OPERATIONAL_DATA,
			EventType.EDGE_IDENTITY,
			IdentityConstants.OperationalData.REQUEST_SOURCE
		)
			.setEventData(Map.of("timezone", "Asia/Tokyo"))
			.build();
		operationalDataListener().hear(original);
		final Event operational = dispatched.get(0);
		assertEquals(IdentityConstants.OperationalData.OPERATIONAL_DATA_TYPE, operational.getType());
		assertEquals(original.getUniqueIdentifier(), operational.getParentID());

		final ArgumentCaptor<ExtensionEventListener> rules = ArgumentCaptor.forClass(ExtensionEventListener.class);
		verify(mockExtensionApi)
			.registerEventListener(
				eq(EventType.EDGE_IDENTITY),
				eq(IdentityConstants.OperationalData.RULE_RESPONSE_SOURCE),
				rules.capture()
			);
		rules
			.getValue()
			.hear(
				new Event.Builder(
					"Forward",
					EventType.EDGE_IDENTITY,
					IdentityConstants.OperationalData.RULE_RESPONSE_SOURCE
				)
					.setEventData(Map.of("timezone", "Asia/Tokyo"))
					.chainToParentEvent(operational)
					.build()
			);
		final Event edge = dispatched.get(1);
		assertEquals(IdentityConstants.OperationalData.EDGE_DEVICE_ATTRIBUTES_TYPE, edge.getType());
		assertEquals(EventSource.REQUEST_CONTENT, edge.getSource());
		assertEquals("Asia/Tokyo", edge.getEventData().get("timezone"));

		final ArgumentCaptor<ExtensionEventListener> edgeResults = ArgumentCaptor.forClass(
			ExtensionEventListener.class
		);
		verify(mockExtensionApi)
			.registerEventListener(
				eq(IdentityConstants.OperationalData.EDGE_DEVICE_ATTRIBUTES_TYPE),
				eq(EventSource.RESPONSE_CONTENT),
				edgeResults.capture()
			);
		edgeResults
			.getValue()
			.hear(
				new Event.Builder(
					"Device Attributes Response",
					IdentityConstants.OperationalData.EDGE_DEVICE_ATTRIBUTES_TYPE,
					EventSource.RESPONSE_CONTENT
				)
					.setEventData(Map.of("status", "success"))
					.chainToParentEvent(edge)
					.build()
			);
		verify(mockExtensionApi)
			.createSharedState(
				anyMap(),
				org.mockito.ArgumentMatchers.<Event>argThat(stateEvent ->
					stateEvent != null && edge.getUniqueIdentifier().equals(stateEvent.getParentID())
				)
			);
	}

	@Test
	public void operationalDataAndResetEvents_waitForBootup() {
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		when(mockIdentityState.bootupIfReady(any())).thenReturn(false);
		for (final Event event : new Event[] {
			new Event.Builder(
				"Forward",
				EventType.EDGE_IDENTITY,
				IdentityConstants.OperationalData.RULE_RESPONSE_SOURCE
			)
				.build(),
			new Event.Builder(
				"Response",
				IdentityConstants.OperationalData.EDGE_DEVICE_ATTRIBUTES_TYPE,
				EventSource.RESPONSE_CONTENT
			)
				.build(),
			new Event.Builder(
				IdentityConstants.EventNames.UPDATE_OPERATIONAL_DATA,
				EventType.EDGE_IDENTITY,
				IdentityConstants.OperationalData.REQUEST_SOURCE
			)
				.build(),
			new Event.Builder("Reset", EventType.GENERIC_IDENTITY, EventSource.REQUEST_RESET).build(),
		}) {
			assertFalse(extension.readyForEvent(event));
		}
	}

	// ========================================================================================
	// onRegistered
	// ========================================================================================
	@Test
	public void test_onRegistered_registersListeners() {
		// test
		extension = new IdentityExtension(mockExtensionApi);
		extension.onRegistered();

		// verify
		verify(mockExtensionApi)
			.registerEventListener(eq(EventType.GENERIC_IDENTITY), eq(EventSource.REQUEST_CONTENT), any());
		verify(mockExtensionApi)
			.registerEventListener(eq(EventType.GENERIC_IDENTITY), eq(EventSource.REQUEST_RESET), any());
		verify(mockExtensionApi)
			.registerEventListener(eq(EventType.PROFILE_ATTRIBUTE), eq(EventSource.REQUEST_CONTENT), any());
		verify(mockExtensionApi)
			.registerEventListener(
				eq(EventType.EDGE_IDENTITY),
				eq(IdentityConstants.OperationalData.REQUEST_SOURCE),
				any()
			);
		verify(mockExtensionApi)
			.registerEventListener(eq(EventType.EDGE_IDENTITY), eq(EventSource.REQUEST_IDENTITY), any());
		verify(mockExtensionApi)
			.registerEventListener(eq(EventType.EDGE_IDENTITY), eq(EventSource.UPDATE_IDENTITY), any());
		verify(mockExtensionApi)
			.registerEventListener(eq(EventType.EDGE_IDENTITY), eq(EventSource.REMOVE_IDENTITY), any());
		verify(mockExtensionApi)
			.registerEventListener(
				eq(EventType.EDGE_IDENTITY),
				eq(IdentityConstants.EventSources.REMOVE_ALL_IDENTITIES),
				any()
			);
		verify(mockExtensionApi).registerEventListener(eq(EventType.HUB), eq(EventSource.SHARED_STATE), any());
		verify(mockExtensionApi)
			.registerEventListener(
				eq(EventType.EDGE_IDENTITY),
				eq(IdentityConstants.OperationalData.RULE_RESPONSE_SOURCE),
				any()
			);
		verify(mockExtensionApi)
			.registerEventListener(
				eq(IdentityConstants.OperationalData.EDGE_DEVICE_ATTRIBUTES_TYPE),
				eq(EventSource.RESPONSE_CONTENT),
				any()
			);
		verifyNoMoreInteractions(mockExtensionApi);
	}

	@Test
	public void test_handleOperationalData_sendsDataToRulesEngine() {
		final Event event = new Event.Builder(
			IdentityConstants.EventNames.UPDATE_OPERATIONAL_DATA,
			EventType.EDGE_IDENTITY,
			IdentityConstants.OperationalData.REQUEST_SOURCE
		)
			.setEventData(Collections.singletonMap(IdentityConstants.OperationalData.TIME_ZONE, "UTC"))
			.build();

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		extension.onRegistered();
		operationalDataListener().hear(event);

		final ArgumentCaptor<Event> response = ArgumentCaptor.forClass(Event.class);
		verify(mockExtensionApi).dispatch(response.capture());
		assertEquals(IdentityConstants.OperationalData.OPERATIONAL_DATA_TYPE, response.getValue().getType());
		assertEquals(event.getUniqueIdentifier(), response.getValue().getParentID());
		assertEquals("UTC", response.getValue().getEventData().get(IdentityConstants.OperationalData.TIME_ZONE));
	}

	@Test
	public void test_handleOperationalData_doesNotReadDedupConfigurationBeforeRules() {
		final Event event = new Event.Builder(
			IdentityConstants.EventNames.UPDATE_OPERATIONAL_DATA,
			EventType.EDGE_IDENTITY,
			IdentityConstants.OperationalData.REQUEST_SOURCE
		)
			.setEventData(Collections.singletonMap(IdentityConstants.OperationalData.TIME_ZONE, "UTC"))
			.build();
		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.Configuration.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(
				new SharedStateResult(
					SharedStateStatus.SET,
					Collections.singletonMap(
						IdentityConstants.OperationalData.OPTIMIZE_OPERATIONAL_PROFILE_DATA_SYNC,
						false
					)
				)
			);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		extension.onRegistered();
		operationalDataListener().hear(event);

		verify(mockExtensionApi, never()).getSharedState(any(), any(), anyBoolean(), any());
	}

	@Test
	public void test_onRegistered_registersOperationalDataListenerOnRequestOperationalDataSource() {
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		extension.onRegistered();

		verify(mockExtensionApi)
			.registerEventListener(
				eq(EventType.EDGE_IDENTITY),
				eq("com.adobe.eventSource.requestOperationalData"),
				any()
			);
	}

	@Test
	public void test_requestContentEvent_doesNotReachOperationalDataSync() {
		final Map<String, ExtensionEventListener> listeners = new HashMap<>();
		doAnswer(call -> {
				listeners.put(call.getArgument(0) + "|" + call.getArgument(1), call.getArgument(2));
				return null;
			})
			.when(mockExtensionApi)
			.registerEventListener(any(), any(), any());
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		extension.onRegistered();
		final Event event = new Event.Builder(
			IdentityConstants.EventNames.UPDATE_OPERATIONAL_DATA,
			EventType.EDGE_IDENTITY,
			EventSource.REQUEST_CONTENT
		)
			.setEventData(Collections.singletonMap(IdentityConstants.OperationalData.TIMEZONE, "UTC"))
			.build();

		// Delivers the event the way the event hub does: only to listeners registered for its type and source.
		final ExtensionEventListener listener = listeners.get(event.getType() + "|" + event.getSource());
		if (listener != null) {
			listener.hear(event);
		}

		verify(mockExtensionApi, never()).dispatch(any());
	}

	@Test
	public void test_requestOperationalDataEventWithOtherName_isSentToRulesEngine() {
		final Event event = new Event.Builder(
			"Other Name",
			EventType.EDGE_IDENTITY,
			IdentityConstants.OperationalData.REQUEST_SOURCE
		)
			.setEventData(Collections.singletonMap(IdentityConstants.OperationalData.TIMEZONE, "UTC"))
			.build();
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		extension.onRegistered();

		operationalDataListener().hear(event);

		final ArgumentCaptor<Event> response = ArgumentCaptor.forClass(Event.class);
		verify(mockExtensionApi).dispatch(response.capture());
		assertEquals(IdentityConstants.OperationalData.OPERATIONAL_DATA_TYPE, response.getValue().getType());
		assertEquals(event.getUniqueIdentifier(), response.getValue().getParentID());
		assertEquals("UTC", response.getValue().getEventData().get(IdentityConstants.OperationalData.TIMEZONE));
	}

	private ExtensionEventListener operationalDataListener() {
		final ArgumentCaptor<ExtensionEventListener> listener = ArgumentCaptor.forClass(ExtensionEventListener.class);
		verify(mockExtensionApi)
			.registerEventListener(
				eq(EventType.EDGE_IDENTITY),
				eq(IdentityConstants.OperationalData.REQUEST_SOURCE),
				listener.capture()
			);
		return listener.getValue();
	}

	// ========================================================================================
	// getName
	// ========================================================================================
	@Test
	public void test_getName() {
		// test
		extension = new IdentityExtension(mockExtensionApi);
		final String moduleName = extension.getName();
		assertEquals("getName should return the correct module name", IdentityConstants.EXTENSION_NAME, moduleName);
	}

	// ========================================================================================
	// getFriendlyName
	// ========================================================================================
	@Test
	public void test_getFriendlyName() {
		extension = new IdentityExtension(mockExtensionApi);

		final String extensionFriendlyName = extension.getFriendlyName();
		assertEquals(
			"getFriendlyName should return the correct friendly name",
			IdentityConstants.EXTENSION_FRIENDLY_NAME,
			extensionFriendlyName
		);
	}

	// ========================================================================================
	// getVersion
	// ========================================================================================
	@Test
	public void test_getVersion() {
		// test
		extension = new IdentityExtension(mockExtensionApi);
		final String moduleVersion = extension.getVersion();
		assertEquals(
			"getVersion should return the correct module version",
			IdentityConstants.EXTENSION_VERSION,
			moduleVersion
		);
	}

	// ========================================================================================
	// readyForEvent(Event event)
	// ========================================================================================
	@Test
	public void test_readyForEvent_cannotBoot() {
		// setup
		when(mockIdentityState.bootupIfReady(any())).thenReturn(false);

		// test and verify
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		assertFalse(extension.readyForEvent(buildUpdateIdentityRequest(Collections.EMPTY_MAP)));
	}

	@Test
	public void test_readyForEvent_GetUrlVariablesRequestButConfigurationStateUnavailable() {
		// setup
		when(mockIdentityState.bootupIfReady(any())).thenReturn(true);
		Event event = new Event.Builder("Test event", EventType.EDGE_IDENTITY, EventSource.REQUEST_IDENTITY)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put("urlvariables", true);
					}
				}
			)
			.build();

		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.Configuration.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(null);

		// test and verify
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		assertFalse(extension.readyForEvent(event));
	}

	@Test
	public void test_readyForEvent_GetUrlVariablesRequest_ConfigurationStatePending() {
		// setup
		when(mockIdentityState.bootupIfReady(any())).thenReturn(true);
		Event event = new Event.Builder("Test event", EventType.EDGE_IDENTITY, EventSource.REQUEST_IDENTITY)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put("urlvariables", true);
					}
				}
			)
			.build();

		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.Configuration.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(new SharedStateResult(SharedStateStatus.PENDING, null));

		// test and verify
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		assertFalse(extension.readyForEvent(event));
	}

	@Test
	public void test_readyForEvent_GetUrlVariablesRequest_ConfigurationStateSet() {
		// setup
		when(mockIdentityState.bootupIfReady(any())).thenReturn(true);
		Event event = new Event.Builder("Test event", EventType.EDGE_IDENTITY, EventSource.REQUEST_IDENTITY)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put("urlvariables", true);
					}
				}
			)
			.build();

		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.Configuration.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(new SharedStateResult(SharedStateStatus.SET, Collections.EMPTY_MAP));

		// test and verify
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		assertTrue(extension.readyForEvent(event));
	}

	@Test
	public void test_readyForEvent_OtherEvent_canBoot() {
		// setup
		when(mockIdentityState.bootupIfReady(any())).thenReturn(true);

		// test and verify
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		assertTrue(extension.readyForEvent(buildUpdateIdentityRequest(Collections.EMPTY_MAP)));
	}

	// ========================================================================================
	// handleRequestIdentity
	// ========================================================================================

	@Test
	public void test_handleRequestIdentity_DispatchesResponseEvent_PersistedECIDExists() {
		// setup
		final IdentityProperties properties = new IdentityProperties();
		properties.setECID(new ECID()); // simulate persisted ECID
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		Event event = new Event.Builder("Test event", EventType.EDGE_IDENTITY, EventSource.REQUEST_IDENTITY).build();
		final ArgumentCaptor<Event> responseEventCaptor = ArgumentCaptor.forClass(Event.class);

		// test
		extension.handleRequestIdentity(event);

		// verify that an event is dispatched
		verify(mockExtensionApi).dispatch(responseEventCaptor.capture());

		// verify that it is a response event to the incident event
		final Event capturedResponseEvent = responseEventCaptor.getValue();
		assertEquals(capturedResponseEvent.getResponseID(), event.getUniqueIdentifier());

		// verify that the data sent in the response event contains the ecid from properties
		final Event ecidResponseEvent = responseEventCaptor.getAllValues().get(0);
		final IdentityMap identityMap = IdentityMap.fromXDMMap(ecidResponseEvent.getEventData());
		assertNotNull(identityMap);
		final String ecid = identityMap.getIdentityItemsForNamespace("ECID").get(0).getId();
		assertEquals(ecid, properties.getECID().toString());
	}

	// ========================================================================================
	// handleIdentityDirectECIDUpdate
	// ========================================================================================

	@Test
	public void test_handleIdentityDirectECIDUpdate_notAnIdentityDirectStateUpdate() {
		final Event event = new Event.Builder(
			"Not an IdentityDirect State event",
			EventType.HUB,
			EventSource.SHARED_STATE
		)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put(IdentityConstants.EventDataKeys.STATE_OWNER, "Some.Other.Extension.Name");
					}
				}
			)
			.build();

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		extension.handleIdentityDirectECIDUpdate(event);

		verify(mockExtensionApi, never()).getSharedState(any(), any(), anyBoolean(), any());
		verify(mockIdentityState, never()).updateLegacyExperienceCloudId(any());
		verify(mockExtensionApi, never()).createXDMSharedState(any(), any());
	}

	@Test
	public void test_handleIdentityDirectECIDUpdate_identityDirectStateResultIsNull() {
		final Event event = new Event.Builder("IdentityDirect State event", EventType.HUB, EventSource.SHARED_STATE)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put(
							IdentityConstants.EventDataKeys.STATE_OWNER,
							IdentityConstants.SharedState.IdentityDirect.NAME
						);
					}
				}
			)
			.build();
		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.IdentityDirect.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(null);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		extension.handleIdentityDirectECIDUpdate(event);

		verify(mockExtensionApi)
			.getSharedState(
				IdentityConstants.SharedState.IdentityDirect.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			);
		verify(mockIdentityState, never()).updateLegacyExperienceCloudId(any());
		verify(mockExtensionApi, never()).createXDMSharedState(any(), any());
	}

	@Test
	public void test_handleIdentityDirectECIDUpdate_identityDirectStateIsNull() {
		final Event event = new Event.Builder("IdentityDirect State event", EventType.HUB, EventSource.SHARED_STATE)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put(
							IdentityConstants.EventDataKeys.STATE_OWNER,
							IdentityConstants.SharedState.IdentityDirect.NAME
						);
					}
				}
			)
			.build();
		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.IdentityDirect.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(new SharedStateResult(SharedStateStatus.SET, null));

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		extension.handleIdentityDirectECIDUpdate(event);

		verify(mockExtensionApi)
			.getSharedState(
				IdentityConstants.SharedState.IdentityDirect.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			);
		verify(mockIdentityState, never()).updateLegacyExperienceCloudId(any());
		verify(mockExtensionApi, never()).createXDMSharedState(any(), any());
	}

	@Test
	public void test_handleIdentityDirectECIDUpdate_legacyEcidUpdateFailed() {
		final Event event = new Event.Builder("IdentityDirect State event", EventType.HUB, EventSource.SHARED_STATE)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put(
							IdentityConstants.EventDataKeys.STATE_OWNER,
							IdentityConstants.SharedState.IdentityDirect.NAME
						);
					}
				}
			)
			.build();

		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.IdentityDirect.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(
				new SharedStateResult(
					SharedStateStatus.SET,
					Collections.singletonMap(IdentityConstants.SharedState.IdentityDirect.ECID, null)
				)
			);
		when(mockIdentityState.updateLegacyExperienceCloudId(any())).thenReturn(false);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		extension.handleIdentityDirectECIDUpdate(event);

		verify(mockExtensionApi)
			.getSharedState(
				IdentityConstants.SharedState.IdentityDirect.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			);
		verify(mockIdentityState).updateLegacyExperienceCloudId(null);
		verify(mockExtensionApi, never()).createXDMSharedState(any(), any());
	}

	@Test
	public void test_handleIdentityDirectECIDUpdate_identityDirectStateValidECID() {
		final Event event = new Event.Builder("IdentityDirect State event", EventType.HUB, EventSource.SHARED_STATE)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put(
							IdentityConstants.EventDataKeys.STATE_OWNER,
							IdentityConstants.SharedState.IdentityDirect.NAME
						);
					}
				}
			)
			.build();

		final ECID legacyEcid = new ECID();

		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.IdentityDirect.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(
				new SharedStateResult(
					SharedStateStatus.SET,
					new HashMap<String, Object>() {
						{
							{
								put(IdentityConstants.SharedState.IdentityDirect.ECID, legacyEcid.toString());
							}
						}
					}
				)
			);
		when(mockIdentityState.updateLegacyExperienceCloudId(any())).thenReturn(true);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);
		when(mockIdentityState.getIdentityProperties()).thenReturn(new IdentityProperties());

		extension.handleIdentityDirectECIDUpdate(event);

		verify(mockExtensionApi)
			.getSharedState(
				IdentityConstants.SharedState.IdentityDirect.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			);
		verify(mockIdentityState).updateLegacyExperienceCloudId(legacyEcid);
		verify(mockExtensionApi)
			.createXDMSharedState(mockIdentityState.getIdentityProperties().toXDMData(false), event);
	}

	// ========================================================================================
	// handleUrlVariablesRequest
	// ========================================================================================

	@Test
	public void test_handleUrlVariablesRequest_whenOrgIdAndECIDNotPresent_returnsNull() {
		// setup
		Event event = new Event.Builder("Test event", EventType.EDGE_IDENTITY, EventSource.REQUEST_IDENTITY)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put("urlvariables", true);
					}
				}
			)
			.build();
		// Simulate null config state
		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.Configuration.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(null);

		final IdentityProperties properties = new IdentityProperties();
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		final ArgumentCaptor<Event> responseEventCaptor = ArgumentCaptor.forClass(Event.class);

		// test
		extension.handleUrlVariablesRequest(event);

		// verify that response event is dispatched
		verify(mockExtensionApi).dispatch(responseEventCaptor.capture());

		// verify that the response event contains "urlvariables" property
		final Event capturedResponseEvent = responseEventCaptor.getValue();
		final Map<String, Object> data = capturedResponseEvent.getEventData();
		assertTrue(data.containsKey("urlvariables"));

		// verify that the response event data has no values for "urlvariables" key
		final String urlvariables = (String) data.get("urlvariables");
		assertNull(urlvariables);
	}

	@Test
	public void test_handleUrlVariablesRequest_whenOrgIdPresentAndECIDNotPresent_returnsNull() {
		// setup
		Event event = new Event.Builder("Test event", EventType.EDGE_IDENTITY, EventSource.REQUEST_IDENTITY)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put("urlvariables", true);
					}
				}
			)
			.build();

		// Simulate valid config state
		final SharedStateResult configSharedStateResult = new SharedStateResult(
			SharedStateStatus.SET,
			Collections.singletonMap(
				IdentityConstants.SharedState.Configuration.EXPERIENCE_CLOUD_ORGID,
				"SomeOrgId@AdobeOrg"
			)
		);
		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.Configuration.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(configSharedStateResult);

		final IdentityProperties properties = new IdentityProperties(); // Simulate Absent ECID
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		final ArgumentCaptor<Event> responseEventCaptor = ArgumentCaptor.forClass(Event.class);

		// test
		extension.handleUrlVariablesRequest(event);

		// verify that response event is dispatched
		verify(mockExtensionApi).dispatch(responseEventCaptor.capture());
		final Event capturedResponseEvent = responseEventCaptor.getValue();

		// verify that the response event is sent to the incident event
		assertEquals(event.getUniqueIdentifier(), capturedResponseEvent.getResponseID());

		// verify that the response event contains "urlvariables" property
		final Map<String, Object> data = capturedResponseEvent.getEventData();
		assertTrue(data.containsKey("urlvariables"));

		// verify that the response event data has no values for "urlvariables" key
		final String urlvariables = (String) data.get("urlvariables");
		assertNull(urlvariables);
	}

	@Test
	public void test_handleUrlVariablesRequest_whenOrgIdAndECIDPresent_returnsValidUrlVariables() {
		// setup
		Event event = new Event.Builder("Test event", EventType.EDGE_IDENTITY, EventSource.REQUEST_IDENTITY)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put("urlvariables", true);
					}
				}
			)
			.build();

		// Simulate valid config state
		final SharedStateResult configSharedStateResult = new SharedStateResult(
			SharedStateStatus.SET,
			Collections.singletonMap(
				IdentityConstants.SharedState.Configuration.EXPERIENCE_CLOUD_ORGID,
				"SomeOrgId@AdobeOrg"
			)
		);
		when(
			mockExtensionApi.getSharedState(
				IdentityConstants.SharedState.Configuration.NAME,
				event,
				false,
				SharedStateResolution.LAST_SET
			)
		)
			.thenReturn(configSharedStateResult);

		final IdentityProperties properties = new IdentityProperties();
		properties.setECID(new ECID());
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// test
		extension.handleUrlVariablesRequest(event);

		// verify that response event is dispatched
		final ArgumentCaptor<Event> responseEventCaptor = ArgumentCaptor.forClass(Event.class);
		verify(mockExtensionApi).dispatch(responseEventCaptor.capture());
		final Event capturedResponseEvent = responseEventCaptor.getValue();

		// verify that the response event is sent to the incident event
		assertEquals(event.getUniqueIdentifier(), capturedResponseEvent.getResponseID());

		// verify that the response event contains "urlvariables" property
		final Map<String, Object> data = capturedResponseEvent.getEventData();
		assertTrue(data.containsKey("urlvariables"));

		final String urlvariables = (String) data.get("urlvariables");
		final String expectedUrlVariableTSString = "adobe_mc=TS%3";
		final String expectedUrlVariableIdentifiersString =
			"%7CMCMID%3D" + properties.getECID() + "%7CMCORGID%3DSomeOrgId%40AdobeOrg";

		assertNotNull(urlvariables);
		assertTrue(urlvariables.contains("adobe_mc="));
		assertTrue(urlvariables.contains(expectedUrlVariableTSString));
		assertTrue(urlvariables.contains(expectedUrlVariableIdentifiersString));
	}

	// ========================================================================================
	// handleUpdateIdentities
	// ========================================================================================

	@Test
	public void test_handleUpdateIdentities_whenValidData_updatesCustomerIdentifiers_updatesSharedState() {
		// setup
		final IdentityProperties properties = new IdentityProperties();
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);

		// simulate an update to the identity properties
		doAnswer(invocation -> {
				final IdentityMap arg = (IdentityMap) invocation.getArgument(0);
				properties.updateCustomerIdentifiers(arg);
				return null;
			})
			.when(mockIdentityState)
			.updateCustomerIdentifiers(any());
		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// test
		final Map<String, Object> identityXDM = createXDMIdentityMap(
			new TestItem("id1", "somevalue"),
			new TestItem("id2", "othervalue")
		);
		final Event updateIdentityEvent = new Event.Builder(
			"Update Identity Event",
			EventType.EDGE_IDENTITY,
			EventSource.UPDATE_IDENTITY
		)
			.setEventData(identityXDM)
			.build();
		extension.handleUpdateIdentities(updateIdentityEvent);

		// verify identifiers updated
		final ArgumentCaptor<IdentityMap> identityMapCaptor = ArgumentCaptor.forClass(IdentityMap.class);
		verify(mockIdentityState).updateCustomerIdentifiers(identityMapCaptor.capture());
		assertEquals(identityXDM, identityMapCaptor.getValue().asXDMMap(false));

		// verify pending state is created and resolved
		verify(mockExtensionApi).createPendingXDMSharedState(eq(updateIdentityEvent));
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));

		verify(mockExtensionApi, never()).dispatch(any());
	}

	@Test
	public void test_handleUpdateIdentities_nullEventData_returns() {
		// setup
		final IdentityProperties properties = new IdentityProperties();
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// test
		final Event updateIdentityEvent = new Event.Builder(
			"Update Identity Event",
			EventType.EDGE_IDENTITY,
			EventSource.UPDATE_IDENTITY
		) // no event data
			.build();
		extension.handleUpdateIdentities(updateIdentityEvent);

		// verify that identifiers are not updated
		verify(mockIdentityState, never()).updateCustomerIdentifiers(any());
		// verify that no event is dispatched
		verify(mockExtensionApi, never()).dispatch(any());

		// verify pending state is created and resolved
		verify(mockExtensionApi).createPendingXDMSharedState(eq(updateIdentityEvent));
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));
	}

	@Test
	public void test_handleUpdateIdentities_EmptyEventData_returns() {
		// setup
		final IdentityProperties properties = new IdentityProperties();
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// test
		final Event updateIdentityEvent = new Event.Builder(
			"Update Identity Event",
			EventType.EDGE_IDENTITY,
			EventSource.UPDATE_IDENTITY
		)
			.setEventData(new HashMap<>())
			.build();
		extension.handleUpdateIdentities(updateIdentityEvent);

		// verify that identifiers are not updated
		verify(mockIdentityState, never()).updateCustomerIdentifiers(any());
		// verify that no event is dispatched
		verify(mockExtensionApi, never()).dispatch(any());

		// verify pending state is created and resolved
		verify(mockExtensionApi).createPendingXDMSharedState(eq(updateIdentityEvent));
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));
	}

	// ========================================================================================
	// handleRemoveIdentity
	// ========================================================================================
	@Test
	public void test_handleRemoveIdentity_whenValidData_removesCustomerIdentifiers_updatesSharedState() {
		// setup
		Map<String, Object> identityXDM = createXDMIdentityMap(
			new TestItem("UserId", "secretID"),
			new TestItem("PushId", "token")
		);
		final IdentityProperties properties = new IdentityProperties(identityXDM);
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		doAnswer(
			new Answer() {
				@Override
				public Object answer(InvocationOnMock invocation) throws Throwable {
					final IdentityMap args = (IdentityMap) invocation.getArgument(0);
					properties.removeCustomerIdentifiers(args);
					return null;
				}
			}
		)
			.when(mockIdentityState)
			.removeCustomerIdentifiers(any());

		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// test
		final Map<String, Object> removedIdentityXDM = createXDMIdentityMap(new TestItem("UserId", "secretID"));
		final Event removeIdentityEvent = buildRemoveIdentityRequest(removedIdentityXDM);
		extension.handleRemoveIdentity(removeIdentityEvent);

		// verify identifiers removed
		final ArgumentCaptor<IdentityMap> removedIdentityMapCaptor = ArgumentCaptor.forClass(IdentityMap.class);
		verify(mockIdentityState).removeCustomerIdentifiers(removedIdentityMapCaptor.capture());
		assertEquals(
			IdentityMap.fromXDMMap(removedIdentityXDM).toString(),
			removedIdentityMapCaptor.getValue().toString()
		);

		// verify pending state is created and resolved
		verify(mockExtensionApi).createPendingXDMSharedState(eq(removeIdentityEvent));
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));
	}

	@Test
	public void test_handleRemoveIdentity_whenNullData_returns() {
		// setup
		Map<String, Object> identityXDM = createXDMIdentityMap(
			new TestItem("UserId", "secretID"),
			new TestItem("PushId", "token")
		);
		final IdentityProperties properties = new IdentityProperties(identityXDM);
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// test
		final Event removeIdentityEvent = buildRemoveIdentityRequest(null);
		extension.handleRemoveIdentity(removeIdentityEvent);

		// verify identifiers not removed
		verify(mockIdentityState, never()).removeCustomerIdentifiers(any());

		// verify pending state is created and resolved
		verify(mockExtensionApi).createPendingXDMSharedState(eq(removeIdentityEvent));
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));
	}

	@Test
	public void test_handleRemoveIdentity_eventWithEmptyData_returns() {
		// setup
		final IdentityProperties properties = new IdentityProperties();
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// test
		final Event notARemoveIdentityEvent = buildRemoveIdentityRequest(Collections.EMPTY_MAP);
		extension.handleRemoveIdentity(notARemoveIdentityEvent);

		// verify identifiers not removed
		verify(mockIdentityState, never()).removeCustomerIdentifiers(any());

		// verify pending state is created and resolved
		verify(mockExtensionApi).createPendingXDMSharedState(eq(notARemoveIdentityEvent));
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));
	}

	// ========================================================================================
	// handleRemoveAllIdentities
	// ========================================================================================
	@Test
	public void test_handleRemoveAllIdentities_removesCustomerIdentifiers_updatesSharedState() {
		// setup
		Map<String, Object> identityXDM = createXDMIdentityMap(
			new TestItem("UserId", "secretID"),
			new TestItem("PushId", "token")
		);
		final IdentityProperties properties = new IdentityProperties(identityXDM);
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		doAnswer(
			new Answer() {
				@Override
				public Object answer(InvocationOnMock invocation) throws Throwable {
					properties.removeAllCustomerIdentifiers();
					return null;
				}
			}
		)
			.when(mockIdentityState)
			.removeAllCustomerIdentifiers();

		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// test
		final Event removeAllIdentitiesEvent = new Event.Builder(
			IdentityConstants.EventNames.REMOVE_ALL_IDENTITIES,
			EventType.EDGE_IDENTITY,
			IdentityConstants.EventSources.REMOVE_ALL_IDENTITIES
		)
			.build();
		extension.handleRemoveAllIdentities(removeAllIdentitiesEvent);

		// verify identifiers removed
		verify(mockIdentityState).removeAllCustomerIdentifiers();
		assertEquals(Collections.emptyMap(), properties.toXDMData(false));

		// verify pending state is created and resolved with the updated identities
		verify(mockExtensionApi).createPendingXDMSharedState(eq(removeAllIdentitiesEvent));
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));
	}

	@Test
	public void test_handleRemoveAllIdentities_whenNothingToRemove_stillResolvesSharedState() {
		// setup
		final IdentityProperties properties = new IdentityProperties();
		properties.setECID(new ECID("internalECID"));
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);
		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// test
		final Event removeAllIdentitiesEvent = new Event.Builder(
			IdentityConstants.EventNames.REMOVE_ALL_IDENTITIES,
			EventType.EDGE_IDENTITY,
			IdentityConstants.EventSources.REMOVE_ALL_IDENTITIES
		)
			.build();
		extension.handleRemoveAllIdentities(removeAllIdentitiesEvent);

		// verify state is asked to remove, and pending state is resolved with unchanged identities
		verify(mockIdentityState).removeAllCustomerIdentifiers();
		verify(mockExtensionApi).createPendingXDMSharedState(eq(removeAllIdentitiesEvent));
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));
	}

	// ========================================================================================
	// handleRequestContent
	// ========================================================================================

	@Test
	public void test_handleRequestContent() {
		// Setup
		final Event event = new Event.Builder(
			"Test Ad ID event",
			EventType.GENERIC_IDENTITY,
			EventSource.REQUEST_CONTENT
		)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put(IdentityConstants.EventDataKeys.ADVERTISING_IDENTIFIER, "adId");
					}
				}
			)
			.build();

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// Test
		extension.handleRequestContent(event);

		verify(mockIdentityState).updateAdvertisingIdentifier(eq(event), any(SharedStateCallback.class));
	}

	@Test
	public void test_handleRequestContent_EventIsNotAdIdEvent() {
		// Setup
		final Event event = new Event.Builder(
			"Not an Ad ID event",
			EventType.GENERIC_IDENTITY,
			EventSource.REQUEST_CONTENT
		)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put(IdentityConstants.EventDataKeys.URL_VARIABLES, "adId");
					}
				}
			)
			.build();

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// Test
		extension.handleRequestContent(event);

		verify(mockIdentityState, never()).updateAdvertisingIdentifier(eq(event), any(SharedStateCallback.class));
	}

	// ========================================================================================
	// handleProfileAttributes
	// ========================================================================================

	@Test
	public void test_handleProfileAttributes_routesToUpdateProfileAttributes() {
		// Setup
		final Event event = new Event.Builder(
			"Update Profile Attributes",
			EventType.PROFILE_ATTRIBUTE,
			EventSource.REQUEST_CONTENT
		)
			.setEventData(
				new HashMap<String, Object>() {
					{
						put("timeZone", "America/New_York");
					}
				}
			)
			.build();

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		// Test
		extension.handleProfileAttributes(event);

		verify(mockIdentityState).updateProfileAttributes(eq(event), any());
	}

	// ========================================================================================
	// handleRequestReset
	// ========================================================================================

	@Test
	public void test_handleRequestReset() {
		final IdentityProperties properties = new IdentityProperties();
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		Event resetEvent = new Event.Builder("Test event", EventType.EDGE_IDENTITY, EventSource.REQUEST_IDENTITY)
			.build();

		extension.handleRequestReset(resetEvent);

		verify(mockIdentityState).resetIdentifiers();
		// reset also clears the stored profile attributes and operational data (and updates their shared states) for the new ECID
		verify(mockIdentityState).clearProfileAttributes(any(), eq(resetEvent));
		verify(mockExtensionApi)
			.createSharedState(
				eq(Collections.singletonMap("profileAttributes", Collections.emptyMap())),
				eq(resetEvent)
			);

		// verify pending state is created and resolved
		verify(mockExtensionApi).createPendingXDMSharedState(eq(resetEvent));
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));
	}

	@Test
	public void test_handleRequestReset_whenClearingAttributesThrows_stillResolvesXDMSharedState() {
		final IdentityProperties properties = new IdentityProperties();
		when(mockIdentityState.getIdentityProperties()).thenReturn(properties);
		when(mockExtensionApi.createPendingXDMSharedState(any())).thenReturn(mockSharedStateResolver);
		Mockito
			.doThrow(new IllegalStateException("clear failed"))
			.when(mockIdentityState)
			.clearProfileAttributes(any(), any());

		extension = new IdentityExtension(mockExtensionApi, mockIdentityState);

		Event resetEvent = new Event.Builder("Test event", EventType.EDGE_IDENTITY, EventSource.REQUEST_IDENTITY)
			.build();

		extension.handleRequestReset(resetEvent);

		verify(mockIdentityState).resetIdentifiers();
		verify(mockSharedStateResolver).resolve(eq(properties.toXDMData(false)));
	}
}
