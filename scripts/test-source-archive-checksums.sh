#!/usr/bin/env bash
set -euo pipefail

TEST_SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPOSITORY_DIR="$(cd "$TEST_SCRIPT_DIR/.." && pwd)"
TEST_ROOT="$(mktemp -d "${TMPDIR:-/tmp}/folderspan-source-checksums.XXXXXX")"
trap 'rm -rf "$TEST_ROOT"' EXIT

export WORK_DIR="$TEST_ROOT/work"
export OUT_DIR="$TEST_ROOT/out"
export SKIP_DOWNLOAD=0

# shellcheck source=build-ios-native-xcframeworks.sh
source "$TEST_SCRIPT_DIR/build-ios-native-xcframeworks.sh"

fail() {
  echo "校验测试失败: $*" >&2
  exit 1
}

assert_equals() {
  local expected="$1"
  local actual="$2"
  local label="$3"
  [[ "$actual" == "$expected" ]] || fail "$label"
}

assert_equals \
  "9c0f7faeeb306cb14e4279a3e084ca6b596894089a0638e68a07c945a32c9e14" \
  "$(sed -n 's/^distributionSha256Sum=//p' "$REPOSITORY_DIR/gradle/wrapper/gradle-wrapper.properties")" \
  "Gradle distributionSha256Sum 不匹配"
assert_equals "2e8a40b01979afe8be0bbfb3de5dc1c6709fedb46d6c89c10da114ab5fc3d281" "$OPENSSL_SHA256" "OpenSSL SHA-256 不匹配"
assert_equals "d9ec76cbe34db98eec3539fe2c899d26b0c837cb3eb466a56b0f109cabf658f7" "$LIBSSH2_SHA256" "libssh2 SHA-256 不匹配"
assert_equals "0341f1ed97a26c811abaebd37d62b833956792b7607ea3f15d001613c76de202" "$CURL_SHA256" "curl SHA-256 不匹配"
assert_equals "8e1f9efc6b2e0f6546f0fe121ac0ddf4fc2f0908ae5a6bd1f185be7c9e0bcbb3" "$LIBSMB2_SHA256" "libsmb2 SHA-256 不匹配"

mkdir -p "$TEST_ROOT/fixture/source"
printf 'trusted fixture\n' > "$TEST_ROOT/fixture/source/payload.txt"
tar -czf "$TEST_ROOT/trusted.tar.gz" -C "$TEST_ROOT/fixture" source

prepare_dirs
fixture_sha256="$(sha256_file "$TEST_ROOT/trusted.tar.gz")"
download_source "accepted" "file://$TEST_ROOT/trusted.tar.gz" "$fixture_sha256"
assert_equals "trusted fixture" "$(tr -d '\n' < "$SRC_DIR/accepted/payload.txt")" "正确摘要未成功解包"

invalid_sha256="0000000000000000000000000000000000000000000000000000000000000000"
if (download_source "rejected" "file://$TEST_ROOT/trusted.tar.gz" "$invalid_sha256" >/dev/null 2>&1); then
  fail "错误摘要未被拒绝"
fi
[[ ! -e "$SRC_DIR/rejected" ]] || fail "校验失败后仍解包了源码"

if (download_source "malformed" "file://$TEST_ROOT/trusted.tar.gz" "not-a-sha256" >/dev/null 2>&1); then
  fail "格式错误的摘要未被拒绝"
fi
[[ ! -e "$SRC_DIR/malformed" ]] || fail "格式校验失败后仍解包了源码"

echo "供应链归档 SHA-256 校验测试通过"
