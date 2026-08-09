$base = "d:\IT\bot_tele\be_bot_tele\src\main\java\com\botshop"

$mapping = @{
    "User.java" = "user"; "UserRepository.java" = "user"
    
    "LoginRequest.java" = "auth\dto"; "RegisterRequest.java" = "auth\dto"; "JwtResponse.java" = "auth\dto"; "AuthController.java" = "auth"
    
    "Category.java" = "category"; "CategoryRepository.java" = "category"; "CategoryDto.java" = "category\dto"; "CategoryService.java" = "category"; "CategoryController.java" = "category"
    
    "Product.java" = "product"; "ProductRepository.java" = "product"; "ProductDto.java" = "product\dto"; "ProductService.java" = "product"; "ProductController.java" = "product"
    
    "Account.java" = "account"; "AccountImportLog.java" = "account"; "AccountRepository.java" = "account"; "AccountImportLogRepository.java" = "account"; "AccountDto.java" = "account\dto"; "AccountBulkImportRequest.java" = "account\dto"; "AccountService.java" = "account"; "AccountImportService.java" = "account"; "AccountController.java" = "account"
    
    "OrderTable.java" = "order"; "OrderItem.java" = "order"; "OrderRepository.java" = "order"; "OrderItemRepository.java" = "order"
    
    "Wallet.java" = "wallet"; "WalletTransaction.java" = "wallet"; "WalletRepository.java" = "wallet"; "WalletTransactionRepository.java" = "wallet"
    
    "Payment.java" = "payment"; "PaymentConfig.java" = "payment"; "PaymentRepository.java" = "payment"; "PaymentConfigRepository.java" = "payment"
    
    "TelegramCustomer.java" = "customer"; "TelegramCustomerRepository.java" = "customer"
}

$replacements = @{
    "com.botshop.entity.User" = "com.botshop.user.User"
    "com.botshop.repository.UserRepository" = "com.botshop.user.UserRepository"
    
    "com.botshop.dto.LoginRequest" = "com.botshop.auth.dto.LoginRequest"
    "com.botshop.dto.RegisterRequest" = "com.botshop.auth.dto.RegisterRequest"
    "com.botshop.dto.JwtResponse" = "com.botshop.auth.dto.JwtResponse"
    "com.botshop.controller.AuthController" = "com.botshop.auth.controller.AuthController"
    
    "com.botshop.entity.Category" = "com.botshop.category.entity.Category"
    "com.botshop.repository.CategoryRepository" = "com.botshop.category.repository.CategoryRepository"
    "com.botshop.dto.CategoryDto" = "com.botshop.category.dto.CategoryDto"
    "com.botshop.service.CategoryService" = "com.botshop.category.service.CategoryService"
    "com.botshop.controller.CategoryController" = "com.botshop.category.controller.CategoryController"
    
    "com.botshop.entity.Product" = "com.botshop.product.entity.Product"
    "com.botshop.repository.ProductRepository" = "com.botshop.product.repository.ProductRepository"
    "com.botshop.dto.ProductDto" = "com.botshop.product.dto.ProductDto"
    "com.botshop.service.ProductService" = "com.botshop.product.service.ProductService"
    "com.botshop.controller.ProductController" = "com.botshop.product.controller.ProductController"
    
    "com.botshop.entity.Account" = "com.botshop.account.entity.Account"
    "com.botshop.entity.AccountImportLog" = "com.botshop.account.entity.AccountImportLog"
    "com.botshop.repository.AccountRepository" = "com.botshop.account.repository.AccountRepository"
    "com.botshop.repository.AccountImportLogRepository" = "com.botshop.account.repository.AccountImportLogRepository"
    "com.botshop.dto.AccountDto" = "com.botshop.account.dto.AccountDto"
    "com.botshop.dto.AccountBulkImportRequest" = "com.botshop.account.dto.AccountBulkImportRequest"
    "com.botshop.service.AccountService" = "com.botshop.account.service.AccountService"
    "com.botshop.service.AccountImportService" = "com.botshop.account.service.AccountImportService"
    "com.botshop.controller.AccountController" = "com.botshop.account.controller.AccountController"
    
    "com.botshop.entity.OrderTable" = "com.botshop.order.entity.OrderTable"
    "com.botshop.entity.OrderItem" = "com.botshop.order.entity.OrderItem"
    "com.botshop.repository.OrderRepository" = "com.botshop.order.repository.OrderRepository"
    "com.botshop.repository.OrderItemRepository" = "com.botshop.order.repository.OrderItemRepository"
    
    "com.botshop.entity.Wallet" = "com.botshop.wallet.entity.Wallet"
    "com.botshop.entity.WalletTransaction" = "com.botshop.wallet.entity.WalletTransaction"
    "com.botshop.repository.WalletRepository" = "com.botshop.wallet.repository.WalletRepository"
    "com.botshop.repository.WalletTransactionRepository" = "com.botshop.wallet.repository.WalletTransactionRepository"
    
    "com.botshop.entity.Payment" = "com.botshop.payment.entity.Payment"
    "com.botshop.entity.PaymentConfig" = "com.botshop.payment.entity.PaymentConfig"
    "com.botshop.repository.PaymentRepository" = "com.botshop.payment.repository.PaymentRepository"
    "com.botshop.repository.PaymentConfigRepository" = "com.botshop.payment.repository.PaymentConfigRepository"
    
    "com.botshop.entity.TelegramCustomer" = "com.botshop.customer.entity.TelegramCustomer"
    "com.botshop.repository.TelegramCustomerRepository" = "com.botshop.customer.repository.TelegramCustomerRepository"
}

# 1. Move files and update package declaration
Get-ChildItem -Path "$base" -Recurse -File -Include *.java | ForEach-Object {
    $file = $_
    $filename = $file.Name
    
    if ($mapping.ContainsKey($filename)) {
        $featureDir = $mapping[$filename]
        $destDir = Join-Path -Path $base -ChildPath $featureDir
        
        if (!(Test-Path -Path $destDir)) {
            New-Item -ItemType Directory -Path $destDir | Out-Null
        }
        
        $destFile = Join-Path -Path $destDir -ChildPath $filename
        Move-Item -Path $file.FullName -Destination $destFile -Force
        
        # Calculate new package
        $newPackage = "com.botshop." + $featureDir.Replace("\", ".")
        
        # Update package declaration in file
        $content = Get-Content -Path $destFile -Raw
        $content = $content -replace "package com\.botshop\.(entity|dto|repository|service|controller);", "package $newPackage;"
        Set-Content -Path $destFile -Value $content
    }
}

# 2. Search and replace imports in all java files
Get-ChildItem -Path "$base" -Recurse -File -Include *.java | ForEach-Object {
    $file = $_
    $content = Get-Content -Path $file.FullName -Raw
    $modified = $false
    
    foreach ($key in $replacements.Keys) {
        $val = $replacements[$key]
        # Regex escape the key for -match and -replace
        $regexKey = [regex]::Escape("import " + $key + ";")
        if ($content -match $regexKey) {
            $content = $content -replace $regexKey, "import $val;"
            $modified = $true
        }
    }
    
    if ($modified) {
        Set-Content -Path $file.FullName -Value $content
    }
}

# 3. Clean up empty directories
$dirsToRemove = @("entity", "dto", "repository", "service", "controller")
foreach ($dir in $dirsToRemove) {
    $path = Join-Path -Path $base -ChildPath $dir
    if (Test-Path -Path $path) {
        Remove-Item -Path $path -Recurse -Force
    }
}

Write-Output "Refactoring complete."
