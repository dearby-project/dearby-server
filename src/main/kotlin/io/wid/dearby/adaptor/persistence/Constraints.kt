package io.wid.dearby.adaptor.persistence

import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException

// 무결성 위반이 어느 제약에서 났는지(PostgreSQL이 알려 준 제약 이름). 저장소가 이 이름으로 어떤 위반인지 가린다
internal fun constraintOf(e: DataIntegrityViolationException): String? = generateSequence<Throwable>(e) { it.cause }
    .filterIsInstance<PSQLException>()
    .firstOrNull()
    ?.serverErrorMessage
    ?.constraint
