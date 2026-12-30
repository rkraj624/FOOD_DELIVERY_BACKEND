#!/usr/bin/env zsh

BASE_URL="${BASE_URL:-http://localhost:8080}"
USER_ID="${USER_ID:-00000000-0000-0000-0000-000000000000}"
ADDRESS_ID="${ADDRESS_ID:-00000000-0000-0000-0000-000000000000}"

# Register User
curl --request POST "$BASE_URL/v1/users/register" \
  --header 'Content-Type: application/json' \
  --data '{"name":"Ravi Kumar","email":"ravi@example.com","phoneNumber":"+919876543210"}'

# Get User Profile
curl --request GET "$BASE_URL/v1/users/$USER_ID"

# Update User Profile
curl --request PUT "$BASE_URL/v1/users/$USER_ID" \
  --header 'Content-Type: application/json' \
  --data '{"name":"Ravi Kumar Updated","email":"ravi.updated@example.com","phoneNumber":"+919876543211"}'

# Delete User Profile
curl --request DELETE "$BASE_URL/v1/users/$USER_ID"

# List Addresses
curl --request GET "$BASE_URL/v1/users/$USER_ID/addresses?page=0&size=20"

# Create Address
curl --request POST "$BASE_URL/v1/users/$USER_ID/addresses" \
  --header 'Content-Type: application/json' \
  --data '{"labelName":"Home","label":"HOME","street":"123 Main Street","city":"Hyderabad","state":"Telangana","postalCode":"500001","country":"IN","defaultAddress":true}'

# Get Address
curl --request GET "$BASE_URL/v1/users/$USER_ID/addresses/$ADDRESS_ID"

# Update Address
curl --request PUT "$BASE_URL/v1/users/$USER_ID/addresses/$ADDRESS_ID" \
  --header 'Content-Type: application/json' \
  --data '{"labelName":"Office","label":"OFFICE","street":"456 Business Road","city":"Hyderabad","state":"Telangana","postalCode":"500081","country":"IN","defaultAddress":false}'

# Mark Address as Default
curl --request PATCH "$BASE_URL/v1/users/$USER_ID/addresses/$ADDRESS_ID/default"

# Delete Address
curl --request DELETE "$BASE_URL/v1/users/$USER_ID/addresses/$ADDRESS_ID"

