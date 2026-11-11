package io.wid.dearby.domain.profile

import io.wid.dearby.domain.InvalidInputException

// 연락처 하나(docs/api/profile.md "연락처", 2026-11-09 사용자 결정 #49). value는 종류에 따라 이메일 주소, 전화번호, 그 서비스의 사용자 이름이다
// (Instagram·LINE·WhatsApp 주소는 클라이언트가 붙인다. WhatsApp의 value는 국제 형식 전화번호의 숫자만이다). externalId는 연결 종류의 그 계정 id(디스코드 사용자 id)이고 다른 종류는 null이다.
// isPublic은 교환 전 프로필에 보일지다(#33). 불변이고 규칙은 init이 보므로 copy로도 어길 수 없다(#35).
// 사용자가 넣은 값은 entered로 만들고, 디스코드는 저장소가 연결된 디스코드 계정(user_identities, 읽기만)에서 읽어 만든다(형식을 보지 않는다).
// 형식을 좁히면 이미 저장한 행을 불러오지 못할 수 있으니 그때는 마이그레이션으로 행을 고친다.
// isVerified는 인증을 거친 값인지다(이메일 #163, 전화 #164). 인증할 수 있는 종류(ContactType.verifiable)만 참일 수 있고 사용자가 넣은 값은 인증 안 됨으로 시작한다
data class Contact(
    val type: ContactType,
    val value: String,
    val isPublic: Boolean,
    val externalId: String?,
    val isVerified: Boolean = false,
) {
    init {
        check(type.connected == (externalId != null)) { "$type contact with externalId $externalId" }
        check(!isVerified || type.verifiable) { "Verified $type contact" }
        if (type.connected) {
            check(value.isNotBlank()) { "$type contact without username" }
        } else {
            requireText(value, type.label, type.maxLength)
            if (!type.matches(value)) throw InvalidInputException("${type.label} 형식이 올바르지 않습니다")
        }
    }

    companion object {
        /**
         * 사용자가 넣은 연락처(입력 종류): 앞뒤 공백을 지우고(Instagram·LINE은 앞의 @ 하나도 뗀다. LINE은 ~ 하나도 떼고 소문자로 바꾼다. WhatsApp은 +·공백·하이픈·괄호를 떼 숫자만 남긴다) 그 종류의 형식을 확인한다.
         * @throws InvalidInputException 연결 종류일 때(디스코드는 디스코드 연결로 넣는다), 값이 비었거나 형식에 맞지 않을 때
         */
        @Throws(InvalidInputException::class)
        fun entered(type: ContactType, value: String?, isPublic: Boolean): Contact {
            if (type.connected) throw InvalidInputException("${type.label} 계정은 연결해서 넣습니다")
            val trimmed = value.orEmpty().trim()
            val entered = when (type) {
                ContactType.INSTAGRAM -> trimmed.removePrefix("@")
                ContactType.LINE -> trimmed.removePrefix("@").removePrefix("~").lowercase()
                ContactType.WHATSAPP -> trimmed.filterNot { it in WHATSAPP_SEPARATORS || it.isWhitespace() }
                else -> trimmed
            }.trim().ifEmpty { throw InvalidInputException(type.missingMessage) }
            if (type == ContactType.WHATSAPP && entered.startsWith("0")) {
                throw InvalidInputException("WhatsApp 번호는 나라 번호부터 넣어 주세요(한국은 010이 아니라 8210으로 시작합니다)")
            }
            return Contact(type, entered, isPublic, externalId = null)
        }

        /**
         * 인증을 거친 이메일(#163). 형식은 entered와 같게 본다(인증 요청 때 이미 본 값이다).
         * @throws InvalidInputException 값이 비었거나 형식에 맞지 않을 때
         */
        @Throws(InvalidInputException::class)
        fun verifiedEmail(email: String, isPublic: Boolean): Contact =
            entered(ContactType.EMAIL, email, isPublic).copy(isVerified = true)

        /**
         * 인증을 거친 전화번호(#164). 형식은 entered와 같게 본다(Firebase가 준 국제 형식 +82…가 그대로 맞는다).
         * @throws InvalidInputException 값이 비었거나 형식에 맞지 않을 때
         */
        @Throws(InvalidInputException::class)
        fun verifiedPhone(phone: String, isPublic: Boolean): Contact =
            entered(ContactType.PHONE, phone, isPublic).copy(isVerified = true)
    }
}

// 종류마다의 길이(글자 수). 가장 긴 이메일이 DB 칸(profile_contacts.value) 길이와 같다
private const val EMAIL_MAX = 254
private const val PHONE_MAX = 25
private const val INSTAGRAM_MAX = 30
private const val LINE_MAX = 30
private const val WHATSAPP_MAX = 15
private const val WHATSAPP_SEPARATORS = "+-()"

// 연락처 종류. DB(profile_contacts.type)에는 이름 그대로(EMAIL), API에는 소문자(email)로 쓴다. label은 오류 문장에 넣는 이름이다.
// 형식은 오타를 막을 만큼만 본다(근거는 docs/api/profile.md "연락처"): 맞는 값을 막지 않으려는 것이다. 길이는 DB 칸(254자)보다 짧거나 같다.
// 순서(응답에 오는 순서)는 이 선언 순서다. 종류를 늘리면 테이블의 check도 함께 바꾼다
enum class ContactType(
    val label: String,
    val missingMessage: String = "",
    val maxLength: Int = 0,
    private val format: Regex? = null,
    val connected: Boolean = false,
) {
    // @ 하나와 점이 든 도메인. 길이는 RFC 5321의 주소 길이(254자)
    EMAIL("이메일", "이메일을 입력해 주세요", EMAIL_MAX, Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")),

    // 나라를 가리지 않는다: 숫자 7~15개(E.164는 15자리까지)에 앞의 +와 공백·하이픈·괄호. 받은 그대로 둔다
    PHONE("전화번호", "전화번호를 입력해 주세요", PHONE_MAX, Regex("\\+?(?:[ ()-]*\\d){7,15}[ ()-]*")),

    // 공식 도움말을 확인하지 못했다. 비공식 안내가 말하는 문자(영문·숫자·마침표·밑줄)와 30자만 본다
    INSTAGRAM("Instagram 사용자 이름", "Instagram 사용자 이름을 입력해 주세요", INSTAGRAM_MAX, Regex("[A-Za-z0-9._]{1,30}")),

    // 입력받지 않고 연결한 디스코드 계정의 사용자 이름을 보여 준다(POST /v1/identities/discord)
    DISCORD("디스코드", connected = true),

    // 공식 도움말(help.line.me)이 말하는 문자(영문 소문자·숫자·마침표·하이픈·밑줄)만 본다. 대문자는 entered가 소문자로 바꾼다. 길이는 도움말에 없어 넉넉히 30자까지 받는다
    LINE("LINE ID", "LINE ID를 입력해 주세요", LINE_MAX, Regex("[a-z0-9._-]{1,30}")),

    // 국제 형식 전화번호의 숫자만 저장한다(wa.me 주소의 꼴). 숫자 7~15개(E.164), 0으로 시작하지 않는다
    WHATSAPP("WhatsApp 번호", "WhatsApp 번호를 입력해 주세요", WHATSAPP_MAX, Regex("[1-9][0-9]{6,14}")),
    ;

    val apiName: String get() = name.lowercase()

    // 인증을 거쳐서만 바뀌고 인증 여부(isVerified)를 가지는 종류: 이메일(#163)·전화(#164)
    val verifiable: Boolean get() = this == EMAIL || this == PHONE

    fun matches(value: String): Boolean = format?.matches(value) ?: false

    companion object {
        fun fromApiName(value: String): ContactType? = entries.firstOrNull { it.apiName == value }
    }
}
