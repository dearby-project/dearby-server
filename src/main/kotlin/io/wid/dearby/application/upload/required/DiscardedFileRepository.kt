package io.wid.dearby.application.upload.required

import java.time.OffsetDateTime

// 지울 공개 파일의 대기열(discarded_files, #167). 구현은 adaptor/persistence. add는 파일 칸을 바꾸거나 자원을 지우는 트랜잭션 안에서,
// 나머지는 트랜잭션 밖에서 부른다(문장마다 바로 반영된다)
interface DiscardedFileRepository {

    // 키를 넣는다. 이미 있으면 그대로 둔다
    fun add(keys: Collection<String>, at: OffsetDateTime)

    // 대기열의 키 모두(넣은 순서)
    fun findAll(): List<String>

    fun remove(key: String)

    // 프로필 사진(키)이나 프로그램 커버·로고, 조직 로고, 관련 앱 아이콘(주소) 가운데 아직 그 파일을 가리키는 행이 있는지.
    // 주소 칸은 바깥 주소도 받으므로 다른 자원이 같은 공개 주소를 그대로 넣었을 수 있다. url은 공개 주소 설정이 없으면 null
    fun isReferenced(key: String, url: String?): Boolean
}
