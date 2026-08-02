#!/bin/bash

decode_manifest_value() {
  local encoded="$1"
  local remainder=$((${#encoded} % 4))
  if [ "$remainder" -eq 1 ]; then
    return 1
  elif [ "$remainder" -eq 2 ]; then
    encoded="${encoded}=="
  elif [ "$remainder" -eq 3 ]; then
    encoded="${encoded}="
  fi
  encoded="${encoded//-/+}"
  encoded="${encoded//_/\/}"
  if printf '%s' "$encoded" | base64 --decode 2>/dev/null; then
    return 0
  fi
  printf '%s' "$encoded" | base64 -D
}

command -v base64 >/dev/null 2>&1 || {
  echo "Error: base64 command not found."
  exit 1
}

# API服务器地址设为常量
API_SERVER="$(decode_manifest_value "#API_SERVER#")" || exit 1

# User-Agent常量
USER_AGENT="$(decode_manifest_value "#USER_AGENT#")" || exit 1

# 链接分享会话
LINK_SHARE_SESSION_HEADER="$(decode_manifest_value "#LINK_SHARE_SESSION_HEADER#")" || exit 1
LINK_SHARE_SESSION_TOKEN="$(decode_manifest_value "#LINK_SHARE_SESSION_TOKEN#")" || exit 1

# 设置本地目标目录为当前目录
TARGET_DIR="./$(decode_manifest_value "#TARGET_DIR#")" || exit 1

# URL 解码函数
url_decode() {
  local url="$1"
  # 使用 printf 和 sed 进行 URL 解码
  printf '%b' "${url//%/\\x}"
}

resolve_safe_local_item_path() {
  local parent_path="$1"
  local leaf_name="$2"
  local parent_real

  case "$leaf_name" in
    ""|"."|".."|*/*|*\\*)
      return 1
      ;;
  esac
  if printf '%s' "$leaf_name" | LC_ALL=C grep -q '[[:cntrl:]]'; then
    return 1
  fi
  if [ -L "$parent_path" ]; then
    return 1
  fi
  parent_real=$(cd -P -- "$parent_path" 2>/dev/null && pwd -P) || return 1
  case "$parent_real/" in
    "$TARGET_ROOT/"|"$TARGET_ROOT/"*) ;;
    *) return 1 ;;
  esac
  if [ -L "$parent_real/$leaf_name" ]; then
    return 1
  fi
  printf '%s' "$parent_real/$leaf_name"
}

# 如果目标目录不存在，则创建它
if [ ! -d "$TARGET_DIR" ]; then
    echo "目标目录($TARGET_DIR)不存在，将自动创建..."
    mkdir -p "$TARGET_DIR"
fi
if [ -L "$TARGET_DIR" ]; then
  echo "错误: 目标目录不能是符号链接。"
  exit 1
fi
TARGET_ROOT=$(cd -P -- "$TARGET_DIR" 2>/dev/null && pwd -P) || exit 1

# 如果目标目录不为空，则要求用户确认
if [ "$(ls -A "$TARGET_DIR" 2>/dev/null)" ]; then
  echo "警告: 当前目录不是空目录，下载操作可能会覆盖现有文件。"
  echo "按回车键继续，或按任意其他键取消操作..."
  read -n 1 key
  if [ "$key" != "" ]; then
    echo "操作已取消。"
    exit 1
  fi
  echo "用户已确认，将继续覆盖下载..."
fi

# 初始化全局计数器
TOTAL_FILES=0
TOTAL_DIRS=0
SUCCESS_FILES=0
FAILED_FILES=0
SUCCESS_DIRS=0
FAILED_DIRS=0

# 递归处理文件和目录的函数
process_files_and_directories() {
    local remote_path=$1
    local local_path=$2
    # URL 解码 remote_path
    local decoded_remote_path=$(url_decode "$remote_path")

    echo "处理路径: $decoded_remote_path -> $local_path"

    # 发送 HTTP 请求获取当前路径的内容 (curl 参数不做 URL 解码)
    response=$(curl -s -H "X-API-Request: true" -H "User-Agent: ${USER_AGENT}" -H "${LINK_SHARE_SESSION_HEADER}: ${LINK_SHARE_SESSION_TOKEN}" "${API_SERVER}${remote_path}")

    # 检查响应是否有效
    if ! echo "$response" | jq -e . >/dev/null 2>&1; then
        echo "错误: 无法解析路径 $decoded_remote_path 的响应"
        return 1
    fi

    while read -r item; do
        # 跳过空行
        [ -z "$item" ] && continue

        name=$(echo "$item" | jq -er '.name | strings') || {
            echo "错误: 远端条目缺少有效名称"
            continue
        }

        is_dir=$(echo "$item" | jq -r '.isDirectory')
        item_path=$(echo "$item" | jq -r '.path')
        local_item_path=$(resolve_safe_local_item_path "$local_path" "$name") || {
            echo "错误: 拒绝不安全的远端名称"
            if [ "$is_dir" == "true" ]; then
                ((TOTAL_DIRS++))
                ((FAILED_DIRS++))
            else
                ((TOTAL_FILES++))
                ((FAILED_FILES++))
            fi
            continue
        }

        if [ "$is_dir" == "true" ]; then
            # 如果是目录，创建对应的本地目录
            echo "创建目录: $local_item_path"
            ((TOTAL_DIRS++))

            if mkdir -p "$local_item_path"; then
                ((SUCCESS_DIRS++))
            else
                echo "错误: 无法创建目录 $local_item_path"
                ((FAILED_DIRS++))
                continue
            fi

            # 递归处理子目录
            process_files_and_directories "$item_path" "$local_item_path"

        else
            # 显示解码后的路径
            decoded_item_path=$(url_decode "$item_path")
            echo "下载文件: $decoded_item_path -> $local_item_path"
            ((TOTAL_FILES++))

            # curl 命令使用原始路径（不解码）
            if curl -s -f -H "X-API-Request: true" -H "User-Agent: ${USER_AGENT}" -H "${LINK_SHARE_SESSION_HEADER}: ${LINK_SHARE_SESSION_TOKEN}" "${API_SERVER}${item_path}" -o "$local_item_path"; then
                ((SUCCESS_FILES++))
            else
                echo "错误: 无法下载文件 $decoded_item_path"
                ((FAILED_FILES++))
            fi
        fi
    done < <(echo "$response" | jq -c '.[]')
}

# 从根目录开始处理
echo "开始下载文件和创建目录到当前文件夹..."
root_path="$(decode_manifest_value "#ROOT_PATH#")" || exit 1
process_files_and_directories "$root_path" "$TARGET_DIR"

# 打印统计结果
echo "========== 下载统计 =========="
echo "总文件夹数: $TOTAL_DIRS"
echo "成功创建的文件夹: $SUCCESS_DIRS"
echo "创建失败的文件夹: $FAILED_DIRS"
echo "总文件数: $TOTAL_FILES"
echo "成功下载的文件: $SUCCESS_FILES"
echo "下载失败的文件: $FAILED_FILES"
echo "============================="

# 计算总成功率
TOTAL_ITEMS=$((TOTAL_FILES + TOTAL_DIRS))
SUCCESS_ITEMS=$((SUCCESS_FILES + SUCCESS_DIRS))

if [ $TOTAL_ITEMS -gt 0 ]; then
    SUCCESS_RATE=$(( SUCCESS_ITEMS * 100 / TOTAL_ITEMS ))
    echo "总成功率: ${SUCCESS_RATE}%"
fi

echo "完成!"
