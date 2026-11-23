# 운영 실행 이미지(README "운영 배포"). jOOQ 코드 생성에 DB가 필요해서 jar는 호스트에서 `./gradlew bootJar`로 먼저 만들고 여기서는 담기만 한다

# 활동 임베딩 모델(docs/api/recommendation.md "취향 유사도"): 고정 판(revision) · 체크섬의 공식 safetensors를 받아 ONNX(int8)로 바꾼다.
# 저장소에는 모델 파일을 두지 않는다. 예전 dearby-api batch/Dockerfile의 단계를 그대로 옮겼다(같은 판 · 같은 도구 판이라 같은 모델 id).
# 이 단계는 앱 jar와 무관해 Docker 빌드 캐시에 남고, 판 · 인자를 바꿀 때만 다시 돈다(처음 한 번 몇 분, 받는 것 약 2.3GB).
# EMBEDDING_VARIANT=int8(기본, ONNX Runtime에서 fp32보다 빠름) 또는 fp32. 바꾸면 dearby.embedding.model-id(EMBEDDING_MODEL_ID)도 함께 바꾼다
FROM python:3.12-slim AS embedding-model
ARG EMBEDDING_REPO=nlpai-lab/KURE-v1
ARG EMBEDDING_REVISION=8b418a58414668e75532ed045c22d9ca018ae2b2
ARG EMBEDDING_WEIGHTS_SHA256=c18156e80caf8ff45eb84a24a853130c3bca03087ccb41b051f86e7556bae02c
ARG EMBEDDING_VARIANT=int8
RUN pip install --no-cache-dir torch==2.5.1 --index-url https://download.pytorch.org/whl/cpu \
    && pip install --no-cache-dir transformers==4.46.3 optimum==1.23.3 onnx==1.17.0 onnxruntime==1.20.1 huggingface_hub==0.26.2 sentencepiece==0.2.0
RUN python -c "from huggingface_hub import snapshot_download; snapshot_download('${EMBEDDING_REPO}', revision='${EMBEDDING_REVISION}', local_dir='/src', allow_patterns=['*.json', 'model.safetensors'])" \
    && echo "${EMBEDDING_WEIGHTS_SHA256}  /src/model.safetensors" | sha256sum -c -
RUN optimum-cli export onnx --model /src --task feature-extraction --library-name transformers --opset 17 --framework pt /fp32 \
    && if [ "${EMBEDDING_VARIANT}" = "int8" ]; then \
         case "$(uname -m)" in aarch64|arm64) arch=--arm64 ;; *) arch=--avx2 ;; esac; \
         optimum-cli onnxruntime quantize --onnx_model /fp32 $arch -o /int8 \
         && mkdir /out && cp /int8/model_quantized.onnx /out/model.onnx && cp /fp32/tokenizer.json /out/; \
       else mv /fp32 /out; fi \
    && ls -la /out

FROM eclipse-temurin:25-jre

RUN useradd --system --uid 10001 --home-dir /app dearby
WORKDIR /app
# 모델(약 570MB)을 jar보다 먼저 담아 jar만 바뀐 배포에서는 이 층을 다시 쓴다
COPY --from=embedding-model --chown=dearby:dearby /out /app/models/kure-v1
COPY --chown=dearby:dearby build/libs/app.jar app.jar
USER dearby

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
