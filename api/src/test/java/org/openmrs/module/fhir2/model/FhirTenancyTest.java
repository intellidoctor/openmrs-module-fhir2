/*
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module.fhir2.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Date;
import java.util.function.Function;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.Transaction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Concept;
import org.openmrs.api.context.Context;
import org.openmrs.module.fhir2.BaseFhirContextSensitiveTest;
import org.openmrs.tenancy.TenantContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tasks and diagnostic reports hold patient data, so each belongs to the tenant that made it.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class FhirTenancyTest extends BaseFhirContextSensitiveTest {
	
	@AfterEach
	public void cleanUp() {
		TenantContext.clear();
		deleteAllData();
	}
	
	@Test
	public void task_shouldBeSeenOnlyByTheTenantThatMadeIt() {
		FhirReference owner = new FhirReference();
		owner.setType("Patient");
		owner.setReference("Patient/patient-of-clinic-a");
		stamp(owner);
		FhirTask task = new FhirTask();
		task.setName("Task A");
		task.setStatus(FhirTask.TaskStatus.REQUESTED);
		task.setIntent(FhirTask.TaskIntent.ORDER);
		task.setForReference(owner);
		stamp(task);
		Integer id = inSession("a", session -> {
			session.persist(task);
			return task.getId();
		});
		
		assertNotNull(inSession("a", session -> session.find(FhirTask.class, id).getForReference()));
		assertNull(inSession("b", session -> session.find(FhirTask.class, id)));
		assertEquals(0, count("b", "from FhirTask where uuid = :uuid", task.getUuid()));
		assertEquals(0, count("b", "from FhirReference where uuid = :uuid", owner.getUuid()));
		assertNotNull(inSession(TenantContext.SYSTEM, session -> session.find(FhirTask.class, id)));
	}
	
	@Test
	public void diagnosticReport_shouldBeSeenOnlyByTheTenantThatMadeIt() {
		FhirDiagnosticReport report = new FhirDiagnosticReport();
		report.setStatus(FhirDiagnosticReport.DiagnosticReportStatus.FINAL);
		stamp(report);
		Integer id = inSession("a", session -> {
			// concepts are shared, so tenant a can use one from the standard test data
			report.setCode(session.find(Concept.class, 3));
			session.persist(report);
			return report.getId();
		});
		
		assertNotNull(inSession("a", session -> session.find(FhirDiagnosticReport.class, id)));
		assertNull(inSession("b", session -> session.find(FhirDiagnosticReport.class, id)));
		assertEquals(0, count("b", "from FhirDiagnosticReport where uuid = :uuid", report.getUuid()));
	}
	
	private void stamp(org.openmrs.Auditable auditable) {
		auditable.setCreator(Context.getAuthenticatedUser());
		auditable.setDateCreated(new Date());
	}
	
	private int count(String tenant, String hql, String uuid) {
		return inSession(tenant, session -> session.createQuery(hql, Object.class).setParameter("uuid", uuid).list().size());
	}
	
	private SessionFactory sessionFactory() {
		return applicationContext.getBean("sessionFactory", SessionFactory.class);
	}
	
	/**
	 * Runs the work as one request of the tenant would: in its own session, opened for that tenant. The
	 * test context's shared session can't stand in for this, because its tenant is fixed when it opens.
	 */
	private <T> T inSession(String tenant, Function<Session, T> work) {
		TenantContext.set(tenant);
		try (Session session = sessionFactory().withOptions().tenantIdentifier((Object) tenant).openSession()) {
			Transaction transaction = session.beginTransaction();
			T result = work.apply(session);
			transaction.commit();
			return result;
		} finally {
			TenantContext.clear();
		}
	}
}
